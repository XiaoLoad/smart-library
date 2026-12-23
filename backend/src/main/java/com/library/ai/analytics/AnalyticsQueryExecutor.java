package com.library.ai.analytics;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.jdbc.DataSourceProperties;
import org.springframework.jdbc.datasource.SimpleDriverDataSource;
import org.springframework.stereotype.Component;

import javax.sql.DataSource;
import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.Driver;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Types;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 管理员自由分析只读查询执行器。
 * <p>
 * 安全策略：优先使用 app.analytics 配置的只读账号；未配置时回退主库配置，但每次查询仍强制
 * {@code SET SESSION TRANSACTION READ ONLY} 只读会话、超时、行数与列数上限，且 SQL 已通过
 * {@link AnalyticsQueryGuard} 的视图白名单校验；连接使用独立 SimpleDriverDataSource，不污染主库连接池。
 */
@Slf4j
@Component
public class AnalyticsQueryExecutor {

    /** 单次分析查询最多返回行数（前端卡片与模型上下文都按此控制） */
    public static final int MAX_RESULT_ROWS = 50;
    /** 单次分析查询最多次数（超过直接要求模型精简指标列） */
    public static final int MAX_COLUMNS = 12;
    private static final int QUERY_TIMEOUT_SECONDS = 3;
    private static final int MAX_LABEL_LENGTH = 40;
    private static final int MAX_CELL_LENGTH = 80;
    private static final DateTimeFormatter DATE_TIME_FORMATTER = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    @Autowired
    private DataSourceProperties dataSourceProperties;
    @Value("${app.analytics.url:}")
    private String analyticsUrl;
    @Value("${app.analytics.username:}")
    private String analyticsUsername;
    @Value("${app.analytics.password:}")
    private String analyticsPassword;

    private volatile DataSource analyticsDataSource;

    /**
     * 执行已通过守卫校验的只读 SELECT。
     *
     * @throws IllegalArgumentException 执行失败或结果规模超限（message 为可安全展示/回喂模型的文案）
     */
    public AnalyticsQueryResult execute(String sql) {
        DataSource dataSource = resolveDataSource();
        try (Connection conn = dataSource.getConnection()) {
            conn.setReadOnly(true);
            try (Statement session = conn.createStatement()) {
                session.execute("SET SESSION TRANSACTION READ ONLY");
            }
            try (Statement stmt = conn.createStatement()) {
                stmt.setQueryTimeout(QUERY_TIMEOUT_SECONDS);
                stmt.setMaxRows(MAX_RESULT_ROWS + 1);
                try (ResultSet rs = stmt.executeQuery(sql)) {
                    return readResult(rs);
                }
            }
        } catch (SQLException e) {
            log.warn("[AI分析] 只读查询执行失败：{}", e.getMessage());
            throw new IllegalArgumentException("查询执行失败，请检查统计口径、字段或缩小时间范围");
        }
    }

    private DataSource resolveDataSource() {
        DataSource ds = analyticsDataSource;
        if (ds != null) {
            return ds;
        }
        synchronized (this) {
            if (analyticsDataSource == null) {
                String url = hasText(analyticsUrl) ? analyticsUrl : dataSourceProperties.getUrl();
                String username = hasText(analyticsUsername) ? analyticsUsername : dataSourceProperties.getUsername();
                String password = hasText(analyticsPassword) ? analyticsPassword : dataSourceProperties.getPassword();
                String driverClassName = hasText(dataSourceProperties.getDriverClassName())
                        ? dataSourceProperties.getDriverClassName() : "com.mysql.cj.jdbc.Driver";
                analyticsDataSource = createDataSource(driverClassName, url, username, password);
                if (!hasText(analyticsUsername)) {
                    log.warn("[AI分析] 未配置只读分析账号，回退主库配置；执行层仍强制只读会话与 SQL 校验");
                }
            }
            return analyticsDataSource;
        }
    }

    /**
     * 用本类自己的类加载器显式实例化 JDBC Driver，再交给 SimpleDriverDataSource。
     * <p>
     * 为何不用 DriverManagerDataSource#setDriverClassName：Spring 6.1 的实现通过
     * {@code ClassUtils.getDefaultClassLoader()}（优先线程上下文类加载器 TCCL）反射加载驱动类，
     * 而分析查询在 AI 异步工作线程中执行；Spring Boot 可执行 jar 下工作线程的 TCCL 找不到
     * BOOT-INF/lib 里的 mysql-connector-j，会报 "Could not load JDBC driver class"。
     * 改用本类 ClassLoader 加载并显式传入 Driver 实例，完全不依赖 TCCL。
     */
    private DataSource createDataSource(String driverClassName, String url, String username, String password) {
        try {
            Class<?> driverClass = Class.forName(driverClassName, true, AnalyticsQueryExecutor.class.getClassLoader());
            Driver driver = (Driver) driverClass.getDeclaredConstructor().newInstance();
            return new SimpleDriverDataSource(driver, url, username, password);
        } catch (Exception e) {
            log.error("[AI分析] 初始化只读分析数据源失败：driver={}", driverClassName, e);
            throw new IllegalStateException("只读分析数据源初始化失败");
        }
    }

    private AnalyticsQueryResult readResult(ResultSet rs) throws SQLException {
        ResultSetMetaData meta = rs.getMetaData();
        int columnCount = meta.getColumnCount();
        if (columnCount > MAX_COLUMNS) {
            throw new IllegalArgumentException("查询返回列数过多（最多 " + MAX_COLUMNS + " 列），请减少统计指标列");
        }
        List<AnalyticsQueryResult.Column> columns = new ArrayList<>(columnCount);
        for (int i = 1; i <= columnCount; i++) {
            String label = meta.getColumnLabel(i);
            if (label == null || label.isBlank()) {
                label = "列" + i;
            }
            columns.add(new AnalyticsQueryResult.Column(
                    "c" + (i - 1), truncate(label.strip(), MAX_LABEL_LENGTH), columnType(meta.getColumnType(i))));
        }
        List<Map<String, Object>> rows = new ArrayList<>();
        boolean truncated = false;
        while (rs.next()) {
            if (rows.size() >= MAX_RESULT_ROWS) {
                truncated = true;
                break;
            }
            Map<String, Object> row = new LinkedHashMap<>();
            for (int i = 1; i <= columnCount; i++) {
                row.put("c" + (i - 1), normalizeValue(rs.getObject(i)));
            }
            rows.add(row);
        }
        return new AnalyticsQueryResult(columns, rows, truncated);
    }

    private String columnType(int sqlType) {
        return switch (sqlType) {
            case Types.TINYINT, Types.SMALLINT, Types.INTEGER, Types.BIGINT,
                    Types.FLOAT, Types.REAL, Types.DOUBLE, Types.NUMERIC, Types.DECIMAL -> "number";
            case Types.DATE, Types.TIME, Types.TIMESTAMP, Types.TIME_WITH_TIMEZONE,
                    Types.TIMESTAMP_WITH_TIMEZONE -> "date";
            default -> "string";
        };
    }

    private Object normalizeValue(Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof BigDecimal decimal) {
            return decimal.stripTrailingZeros();
        }
        if (value instanceof Number || value instanceof Boolean) {
            return value;
        }
        if (value instanceof byte[]) {
            return "[binary]";
        }
        if (value instanceof java.sql.Timestamp ts) {
            return ts.toLocalDateTime().format(DATE_TIME_FORMATTER);
        }
        if (value instanceof java.sql.Date date) {
            return date.toLocalDate().toString();
        }
        if (value instanceof java.sql.Time time) {
            return time.toLocalTime().toString();
        }
        if (value instanceof LocalDateTime dateTime) {
            return dateTime.format(DATE_TIME_FORMATTER);
        }
        if (value instanceof LocalDate date) {
            return date.toString();
        }
        if (value instanceof LocalTime time) {
            return time.toString();
        }
        return truncate(value.toString(), MAX_CELL_LENGTH);
    }

    private String truncate(String value, int maxLength) {
        if (value == null) {
            return null;
        }
        return value.length() <= maxLength ? value : value.substring(0, maxLength);
    }

    private boolean hasText(String value) {
        return value != null && !value.isBlank();
    }
}
