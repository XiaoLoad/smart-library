package com.library.ai.analytics;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.jdbc.DataSourceProperties;
import org.springframework.jdbc.datasource.SimpleDriverDataSource;
import org.springframework.test.util.ReflectionTestUtils;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Types;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 只读分析执行器单测：只读会话、超时/行数上限、列元数据与异常脱敏。
 */
class AnalyticsQueryExecutorTest {

    private AnalyticsQueryExecutor executor;
    private DataSource dataSource;
    private Connection connection;
    private Statement statement;
    private ResultSet resultSet;
    private ResultSetMetaData metaData;

    @BeforeEach
    void setUp() throws SQLException {
        executor = new AnalyticsQueryExecutor();
        dataSource = mock(DataSource.class);
        connection = mock(Connection.class);
        statement = mock(Statement.class);
        resultSet = mock(ResultSet.class);
        metaData = mock(ResultSetMetaData.class);
        ReflectionTestUtils.setField(executor, "dataSourceProperties", new DataSourceProperties());
        ReflectionTestUtils.setField(executor, "analyticsDataSource", dataSource);
        when(dataSource.getConnection()).thenReturn(connection);
        when(connection.createStatement()).thenReturn(statement);
        when(statement.executeQuery(anyString())).thenReturn(resultSet);
        when(resultSet.getMetaData()).thenReturn(metaData);
        when(metaData.getColumnCount()).thenReturn(2);
        when(metaData.getColumnLabel(1)).thenReturn("院系");
        when(metaData.getColumnLabel(2)).thenReturn("借阅量");
        when(metaData.getColumnType(1)).thenReturn(Types.VARCHAR);
        when(metaData.getColumnType(2)).thenReturn(Types.BIGINT);
    }

    @Test
    @DisplayName("执行查询：开启只读会话、设置超时/行数，返回列定义与规范化行数据")
    void executesReadOnlyWithLimits() throws SQLException {
        when(resultSet.next()).thenReturn(true, true, false);
        when(resultSet.getObject(1)).thenReturn("计算机学院", "外国语学院");
        when(resultSet.getObject(2)).thenReturn(12L, 3L);

        AnalyticsQueryResult result = executor.execute("SELECT department, COUNT(*) FROM v_analytics_borrow");

        assertThat(result.truncated()).isFalse();
        assertThat(result.columns()).hasSize(2);
        assertThat(result.columns().get(0)).isEqualTo(new AnalyticsQueryResult.Column("c0", "院系", "string"));
        assertThat(result.columns().get(1)).isEqualTo(new AnalyticsQueryResult.Column("c1", "借阅量", "number"));
        assertThat(result.rows()).hasSize(2);
        assertThat(result.rows().get(0)).containsEntry("c0", "计算机学院").containsEntry("c1", 12L);
        verify(connection).setReadOnly(true);
        verify(statement).execute("SET SESSION TRANSACTION READ ONLY");
        verify(statement).setQueryTimeout(3);
        verify(statement).setMaxRows(AnalyticsQueryExecutor.MAX_RESULT_ROWS + 1);
    }

    @Test
    @DisplayName("超过行数上限：只保留前 50 行并标记 truncated")
    void truncatesAtRowLimit() throws SQLException {
        when(resultSet.next()).thenReturn(true);
        when(resultSet.getObject(1)).thenReturn("院系");
        when(resultSet.getObject(2)).thenReturn(1L);

        AnalyticsQueryResult result = executor.execute("SELECT department, COUNT(*) FROM v_analytics_borrow");

        assertThat(result.rows()).hasSize(AnalyticsQueryExecutor.MAX_RESULT_ROWS);
        assertThat(result.truncated()).isTrue();
    }

    @Test
    @DisplayName("列数超限与数据库异常：转成可安全返回的 IllegalArgumentException")
    void rejectsTooManyColumnsAndHidesSqlError() throws SQLException {
        when(metaData.getColumnCount()).thenReturn(13);
        when(resultSet.next()).thenReturn(false);
        assertThatThrownBy(() -> executor.execute("SELECT many FROM v_analytics_borrow"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("列数过多");

        when(connection.createStatement()).thenThrow(new SQLException("Table 'v' doesn't exist"));
        assertThatThrownBy(() -> executor.execute("SELECT department FROM v_analytics_borrow"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("查询执行失败");
        verify(connection, atLeastOnce()).setReadOnly(true);
    }

    @Test
    @DisplayName("数据源初始化不依赖线程上下文类加载器（可执行 jar 工作线程下也能加载驱动）")
    void resolvesDriverWithoutContextClassLoader() {
        ClassLoader original = Thread.currentThread().getContextClassLoader();
        try {
            // 模拟 AI 工作线程 TCCL 看不到应用依赖（隔离类加载器，父为 bootstrap）
            Thread.currentThread().setContextClassLoader(new ClassLoader(null) {
            });
            DataSourceProperties props = new DataSourceProperties();
            props.setUrl("jdbc:mysql://localhost:3306/library_db");
            props.setUsername("u");
            props.setPassword("p");
            props.setDriverClassName("com.mysql.cj.jdbc.Driver");
            ReflectionTestUtils.setField(executor, "dataSourceProperties", props);
            ReflectionTestUtils.setField(executor, "analyticsDataSource", null);

            Object resolved = ReflectionTestUtils.invokeMethod(executor, "resolveDataSource");

            assertThat(resolved).isInstanceOf(SimpleDriverDataSource.class);
        } finally {
            Thread.currentThread().setContextClassLoader(original);
        }
    }
}
