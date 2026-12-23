package com.library.ai.analytics;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 管理员自由分析 SQL 安全网关单测：只允许白名单视图上的单条只读 SELECT。
 */
class AnalyticsQueryGuardTest {

    @ParameterizedTest
    @ValueSource(strings = {
            "SELECT department AS `院系`, COUNT(*) AS `借阅量` FROM v_analytics_borrow WHERE status <> 4 GROUP BY department ORDER BY `借阅量` DESC LIMIT 100",
            "SELECT DATE_FORMAT(borrow_time, '%Y-%m') AS `月份`, COUNT(*) AS `借阅量` FROM v_analytics_borrow "
                    + "WHERE status <> 4 AND borrow_time >= DATE_SUB(CURDATE(), INTERVAL 6 MONTH) "
                    + "GROUP BY DATE_FORMAT(borrow_time, '%Y-%m') ORDER BY `月份` LIMIT 100",
            "SELECT department AS `院系`, SUM(IFNULL(amount, 0)) AS `金额` FROM v_analytics_fine WHERE status = 0 GROUP BY department LIMIT 100;",
            "SELECT category_name AS `分类`, COUNT(*) AS `数量` FROM v_analytics_borrow "
                    + "WHERE category_id IN (SELECT category_id FROM v_analytics_category WHERE level = 1) GROUP BY category_name LIMIT 100",
            "SELECT CAST(COUNT(*) AS DECIMAL(10, 2)) AS `数量` FROM v_analytics_book WHERE status = 1 LIMIT 10",
            // 反引号英文别名带括号不应被当成函数调用（归还率类问题常见写法）
            "SELECT ROUND(SUM(CASE WHEN status = 2 THEN 1 ELSE 0 END) * 100.0 / COUNT(*), 2) "
                    + "AS `return_rate(%)` FROM v_analytics_borrow WHERE status <> 4",
            // JOIN 子查询后的 "(" 不是函数调用
            "SELECT a.department AS `院系`, COUNT(*) AS `借阅量` FROM v_analytics_borrow a "
                    + "JOIN (SELECT user_id FROM v_analytics_reader) b ON a.user_id = b.user_id "
                    + "GROUP BY a.department LIMIT 100"
    })
    @DisplayName("白名单视图上的只读聚合/子查询/日期函数允许通过")
    void allowsReadOnlyAnalyticsQueries(String sql) {
        assertThat(AnalyticsQueryGuard.validate(sql)).isNotBlank();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "DELETE FROM borrows",
            "UPDATE books SET status = 0",
            "INSERT INTO users(username) VALUES ('x')",
            "DROP TABLE books",
            "SELECT * FROM v_analytics_borrow; DROP TABLE books",
            "SELECT * FROM v_analytics_borrow; SELECT * FROM v_analytics_book",
            "SELECT * FROM users",
            "SELECT * FROM borrows b JOIN users u ON u.id = b.user_id",
            "SELECT * FROM mysql.user",
            "SELECT * FROM information_schema.tables",
            "SELECT * FROM v_analytics_borrow -- 注释",
            "SELECT /* 注释 */ * FROM v_analytics_borrow",
            "SELECT SLEEP(3) FROM v_analytics_borrow",
            "SELECT LOAD_FILE('/etc/passwd') FROM v_analytics_borrow",
            "SELECT * FROM v_analytics_borrow INTO OUTFILE '/tmp/x'",
            "SELECT @@version FROM v_analytics_borrow",
            "SELECT * FROM v_analytics_borrow FOR UPDATE",
            "SELECT * FROM v_analytics_borrow FOR SHARE",
            "SELECT * FROM v_analytics_borrow UNION SELECT * FROM v_analytics_book",
            "WITH t AS (SELECT * FROM v_analytics_borrow) SELECT * FROM t",
            "SELECT COUNT(*) FROM library_db.v_analytics_borrow",
            "SELECT * FROM v_analytics_borrow WHERE id = 1 AND 1 = 1 # tail"
    })
    @DisplayName("写操作、多语句、注释、非白名单表/库、危险函数与锁读一律拒绝")
    void rejectsUnsafeSql(String sql) {
        assertThatThrownBy(() -> AnalyticsQueryGuard.validate(sql))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("空 SQL 或超长 SQL 拒绝")
    void rejectsBlankOrTooLongSql() {
        assertThatThrownBy(() -> AnalyticsQueryGuard.validate(null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> AnalyticsQueryGuard.validate("   "))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> AnalyticsQueryGuard.validate("SELECT " + "a".repeat(5000) + " FROM v_analytics_borrow"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("过长");
    }
}
