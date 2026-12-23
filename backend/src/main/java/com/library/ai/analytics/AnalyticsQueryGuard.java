package com.library.ai.analytics;

import net.sf.jsqlparser.JSQLParserException;
import net.sf.jsqlparser.parser.CCJSqlParserUtil;
import net.sf.jsqlparser.statement.Statement;
import net.sf.jsqlparser.statement.select.Select;
import net.sf.jsqlparser.util.TablesNamesFinder;

import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 管理员自由分析 SQL 的确定性安全网关（不依赖提示词或模型自律）。
 * <p>
 * 多层校验：单条语句、无注释/分号、关键字黑名单、JSqlParser AST 根节点必须是 SELECT、
 * 表白名单仅限 v_analytics_* 分析视图、函数白名单、禁止锁读与系统变量；
 * 最终仍由只读会话与只读账号在数据库层兜底。
 */
public final class AnalyticsQueryGuard {

    private static final int MAX_SQL_LENGTH = 4000;
    private static final Set<String> ALLOWED_TABLES = Set.of(
            "v_analytics_borrow", "v_analytics_fine", "v_analytics_book",
            "v_analytics_reader", "v_analytics_category");
    private static final Set<String> ALLOWED_FUNCTIONS = Set.of(
            "count", "sum", "avg", "min", "max", "round", "ifnull", "coalesce", "nullif",
            "date_format", "year", "month", "day", "quarter", "week", "datediff", "timestampdiff",
            "date", "date_add", "date_sub", "curdate", "current_date", "now", "concat", "concat_ws",
            "lower", "upper", "trim", "substring", "length", "char_length", "left", "right",
            "abs", "ceil", "ceiling", "floor", "if", "cast");
    /** 可能出现在 "(" 前但并非函数调用的 SQL 关键字，避免函数白名单误伤 IN (...) / JOIN (...) 等 */
    private static final Set<String> NON_FUNCTION_KEYWORDS = Set.of(
            "select", "from", "where", "and", "or", "not", "in", "exists", "any", "all", "some",
            "between", "like", "case", "when", "then", "else", "end", "as", "on", "using", "having",
            "group", "order", "by", "limit", "offset", "distinct", "over", "partition", "values",
            "is", "escape", "interval", "decimal", "char", "signed", "unsigned", "integer", "datetime", "time",
            "join", "straight_join", "inner", "outer", "cross", "natural");

    private static final Pattern STRING_LITERAL = Pattern.compile("'(?:''|\\\\.|[^'])*'|\"(?:\\\\.|[^\"])*\"");
    /** 反引号标识符（列/表别名）：其中内容不是函数调用，扫描函数白名单前要先剥离 */
    private static final Pattern BACKTICK_IDENTIFIER = Pattern.compile("`(?:``|[^`])*`");
    private static final Pattern FORBIDDEN_KEYWORDS = Pattern.compile(
            "\\b(insert|update|delete|replace|drop|alter|create|truncate|rename|grant|revoke|call|execute|"
                    + "prepare|deallocate|handler|load|lock|unlock|outfile|dumpfile|into|union|intersect|except|with|"
                    + "information_schema|performance_schema|mysql|sys|benchmark|sleep|load_file|get_lock|"
                    + "release_lock|is_free_lock|is_used_lock|master_pos_wait|procedure|analyse|analyze|explain)\\b",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern FOR_LOCKING = Pattern.compile("\\bfor\\s+(update|share)\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern FUNCTION_CALL = Pattern.compile("\\b([a-z_][a-z0-9_]*)\\s*\\(", Pattern.CASE_INSENSITIVE);

    private AnalyticsQueryGuard() {
    }

    /**
     * 校验并返回可执行的 SQL；不通过时抛 {@link IllegalArgumentException}，message 可安全返回给模型修正。
     */
    public static String validate(String rawSql) {
        if (rawSql == null || rawSql.isBlank()) {
            throw new IllegalArgumentException("SQL 不能为空");
        }
        String sql = rawSql.strip();
        while (sql.endsWith(";")) {
            sql = sql.substring(0, sql.length() - 1).strip();
        }
        if (sql.isEmpty()) {
            throw new IllegalArgumentException("SQL 不能为空");
        }
        if (sql.length() > MAX_SQL_LENGTH) {
            throw new IllegalArgumentException("SQL 过长，请精简查询");
        }
        if (sql.indexOf(';') >= 0) {
            throw new IllegalArgumentException("只允许单条 SELECT 语句，禁止分号多语句");
        }
        if (sql.indexOf('\0') >= 0) {
            throw new IllegalArgumentException("SQL 包含非法字符");
        }
        String withoutStrings = BACKTICK_IDENTIFIER.matcher(
                STRING_LITERAL.matcher(sql).replaceAll("''")).replaceAll("``");
        if (withoutStrings.contains("--") || withoutStrings.contains("/*")
                || withoutStrings.contains("*/") || withoutStrings.contains("#") || withoutStrings.contains("@@")) {
            throw new IllegalArgumentException("禁止注释与系统变量");
        }
        if (FORBIDDEN_KEYWORDS.matcher(withoutStrings).find() || FOR_LOCKING.matcher(withoutStrings).find()) {
            throw new IllegalArgumentException("只允许读取 v_analytics_* 分析视图的 SELECT 查询");
        }
        final Statement statement;
        try {
            statement = CCJSqlParserUtil.parse(sql);
        } catch (JSQLParserException e) {
            throw new IllegalArgumentException("SQL 语法无法解析，请检查后重写");
        }
        if (!(statement instanceof Select select) || (select.getWithItemsList() != null
                && !select.getWithItemsList().isEmpty())) {
            throw new IllegalArgumentException("只允许单条 SELECT 查询，禁止 CTE/写操作");
        }
        validateTables(sql);
        validateFunctions(withoutStrings);
        return sql;
    }

    private static void validateTables(String sql) {
        Set<String> tables;
        try {
            tables = TablesNamesFinder.findTables(sql);
        } catch (JSQLParserException e) {
            throw new IllegalArgumentException("SQL 语法无法解析，请检查后重写");
        }
        if (tables == null || tables.isEmpty()) {
            throw new IllegalArgumentException("查询必须来自 v_analytics_* 分析视图");
        }
        for (String table : tables) {
            String name = table == null ? "" : table.replace("`", "").replace("\"", "")
                    .strip().toLowerCase(Locale.ROOT);
            if (name.contains(".") || !ALLOWED_TABLES.contains(name)) {
                throw new IllegalArgumentException("只能查询分析视图（v_analytics_*），禁止访问业务表或系统库");
            }
        }
    }

    private static void validateFunctions(String sqlWithoutStrings) {
        Matcher matcher = FUNCTION_CALL.matcher(sqlWithoutStrings);
        while (matcher.find()) {
            String name = matcher.group(1).toLowerCase(Locale.ROOT);
            if (NON_FUNCTION_KEYWORDS.contains(name)) {
                continue;
            }
            if (!ALLOWED_FUNCTIONS.contains(name)) {
                throw new IllegalArgumentException("不允许使用函数：" + name);
            }
        }
    }
}
