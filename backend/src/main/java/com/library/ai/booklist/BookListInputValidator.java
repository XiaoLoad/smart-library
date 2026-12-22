package com.library.ai.booklist;

import com.library.common.BookListLimits;
import com.library.common.exception.BusinessException;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * AI 书单生成入参边界校验（纯函数，便于单测）。
 * <p>
 * 控制器上的 Bean Validation 只是第一道门，AI 助手工具调用等入口同样会落到
 * {@link BookListAiService}，因此数量与主题必须在服务层再做一次强校验：
 * 越界数量直接 400 拒绝而不是悄悄夹取，避免被篡改参数生成超出上限的书单；
 * 主题拒绝控制字符、结构符号与常见提示词注入语句，并限制长度。
 * SQL 注入由 MyBatis 预编译参数绑定兜底，主题里的 LIKE 通配符另行转义。
 */
public final class BookListInputValidator {

    /** 控制字符（含换行、制表符），主题为单行输入不允许出现 */
    private static final Pattern CONTROL_CHARS = Pattern.compile("\\p{Cntrl}");
    /** 花括号、尖括号、反引号、反斜杠常被用来拼接提示词结构或伪 JSON，主题中不允许 */
    private static final Pattern FORBIDDEN_CHARS = Pattern.compile("[{}<>`\\\\]");
    /** 常见提示词注入/越权改写输出规则的表达（中英文） */
    private static final Pattern PROMPT_INJECTION = Pattern.compile(
            "(?i)(ignore\\s+(all\\s+|any\\s+)?(previous|above|prior|earlier)"
                    + "|disregard\\s+(all\\s+|any\\s+)?(previous|above|prior|earlier)"
                    + "|forget\\s+(all\\s+|any\\s+)?(previous|above|prior|earlier)"
                    + "|system\\s*prompt|system\\s*instruction|developer\\s*(message|prompt)"
                    + "|you\\s+are\\s+now|act\\s+as\\s+(a\\s+|an\\s+)?(system|assistant|developer)"
                    + "|jailbreak|prompt\\s*injection"
                    + "|(^|\\s)(system|assistant|developer|user)\\s*[:：]"
                    + "|忽略(以上|之前|前面|上述|所有|全部)"
                    + "|无视(以上|之前|前面|上述|所有|全部)"
                    + "|系统提示|系统指令|开发者(提示|指令)|越狱|提示词注入"
                    + "|(输出|生成|给我|列出)\\s*\\d{2,}\\s*本"
                    + "|\\d{3,}\\s*本"
                    + "|数量(改为|改成|设为|设定为)\\s*\\d+"
                    + "|(count|limit)\\s*[=:：]\\s*\\d+)");

    /** 调整说明中不允许的尖括号（用于闭合提示词数据标签） */
    private static final Pattern INSTRUCTION_FORBIDDEN = Pattern.compile("[<>]");
    /** 绝对数量调整：改成/调整为/增加到/增加至/补到/补至/保留/只要 N 本 等（覆盖口语多种说法） */
    private static final Pattern COUNT_ABSOLUTE = Pattern.compile(
            "(?:改成|改为|调整为|调整成|调整至|调到|调整到|改到|改至|变成|变为"
                    + "|减少到|减少至|减到|减至|缩减到|缩减至|缩到|缩至"
                    + "|增加到|增加至|增至|加到|加至|扩充到|扩充至|扩充为|扩到|扩至"
                    + "|补充到|补充至|补充为|补到|补至|补足到|补足至|补足为|补成|补满|补够"
                    + "|凑到|凑至|凑够|凑满|凑成|达到|提升到|提升至|提到|上调到|上调至|涨到|涨至"
                    + "|总共|一共|共|保留|只要|只需|至少|最少|最多|上限为|上限|顶多|控制在|限定为|限为|来|要)"
                    + "\\s*(\\d{1,2}|[一二两三四五六七八九十]{1,3})\\s*本");
    /** 整句只给数量：如「12本」「12本就行」 */
    private static final Pattern COUNT_BARE = Pattern.compile(
            "^\\s*(?:就|要|来)?\\s*(\\d{1,2}|[一二两三四五六七八九十]{1,3})\\s*本\\s*(?:吧|就行|即可|就好)?\\s*$");
    /** 相对数量调整：减少/去掉/增加/补 N 本 */
    private static final Pattern COUNT_DELTA = Pattern.compile(
            "(减少|缩减|删减|去掉|删掉|删除|移除|减去|减掉|减|增加|扩充|补充|添加|多加|多来|加上|补|加|少要|多要)"
                    + "\\s*(\\d{1,2}|[一二两三四五六七八九十]{1,3})\\s*本");
    /** 判断调整要求是否只涉及数量（用于召回时避免拿「增加至12本」这类数量句去做主题语义检索） */
    private static final Pattern COUNT_FILLER = Pattern.compile(
            "帮我|请|麻烦|把|书单|数量|书目|一下|一点|一些|再|就|可以|即可|左右|上下|吧|呢|的|\\d+|[零一二两三四五六七八九十]+");
    /** 中文数字字符表（下标即数值）；「两」在解析时单独映射为 2 */
    private static final String CN_DIGITS = "零一二三四五六七八九";
    private static final int TEN = 10;
    private static final int MAX_CN_LEN = 3;
    /** 调整要求中显式包含已读图书的正向表达（动词在前或在后均可，如「包含已读」「已读的也加进来」） */
    private static final Pattern INCLUDE_READ_POSITIVE = Pattern.compile(
            "(?:包含|包括|加上|加入|允许|带上|涵盖)[^，。；,.;]{0,6}(?:已读|读过)"
                    + "|(?:已读|读过)[^，。；,.;]{0,8}(?:也加|加进|加入|加上|包含|包括|一起|带上|可以加|也可以)");
    /** 调整要求中显式排除已读图书的负向表达（动词在前或在后均可，如「不要包含已读」「已读的不要」） */
    private static final Pattern INCLUDE_READ_NEGATIVE = Pattern.compile(
            "(?:不要|别|排除|不含|去掉|剔除)[^，。；,.;]{0,6}(?:已读|读过)"
                    + "|(?:已读|读过)[^，。；,.;]{0,8}(?:不要|别|排除|不含|去掉|剔除)");

    private BookListInputValidator() {
    }

    /**
     * 校验并归一化主题：空白归一为 null；越界长度、控制字符、结构符号、注入语句一律 400。
     */
    public static String validateTheme(String raw) {
        if (raw == null) {
            return null;
        }
        if (CONTROL_CHARS.matcher(raw).find()) {
            throw new BusinessException(400, "主题不能包含换行或控制字符");
        }
        String trimmed = raw.strip();
        if (trimmed.isEmpty()) {
            return null;
        }
        if (trimmed.length() > BookListLimits.AI_THEME_MAX_LEN) {
            throw new BusinessException(400, "主题不能超过 " + BookListLimits.AI_THEME_MAX_LEN + " 字");
        }
        if (FORBIDDEN_CHARS.matcher(trimmed).find()) {
            throw new BusinessException(400, "主题包含不支持的符号");
        }
        if (PROMPT_INJECTION.matcher(trimmed).find()) {
            throw new BusinessException(400, "主题包含疑似指令内容，请只填写阅读兴趣或主题关键词");
        }
        return trimmed.replaceAll("[\\s\\u3000]+", " ");
    }

    /**
     * 校验生成数量：为空取默认值；超出 4-12 直接拒绝，避免被篡改参数生成大量书目。
     */
    public static int validateCount(Integer count) {
        if (count == null) {
            return BookListLimits.AI_DEFAULT_COUNT;
        }
        if (count < BookListLimits.AI_MIN_COUNT || count > BookListLimits.AI_MAX_COUNT) {
            throw new BusinessException(400,
                    "生成数量需在 " + BookListLimits.AI_MIN_COUNT + "-" + BookListLimits.AI_MAX_COUNT + " 本之间");
        }
        return count;
    }

    /**
     * 校验并归一化对话调整要求：非空、限长、拒绝控制字符与尖括号。
     * <p>
     * 调整要求允许出现「改成5本」这类数量表达（主题校验禁止，但调整书单时是合法指令），
     * 数量本身由 {@link #extractTargetCount} 解析并校验 4-12 范围。
     */
    public static String validateInstruction(String raw) {
        if (raw == null || raw.strip().isEmpty()) {
            throw new BusinessException(400, "请说明想要如何调整书单");
        }
        if (CONTROL_CHARS.matcher(raw).find()) {
            throw new BusinessException(400, "调整要求不能包含换行或控制字符");
        }
        String trimmed = raw.strip();
        if (trimmed.length() > BookListLimits.AI_INSTRUCTION_MAX_LEN) {
            throw new BusinessException(400,
                    "调整要求不能超过 " + BookListLimits.AI_INSTRUCTION_MAX_LEN + " 字");
        }
        if (INSTRUCTION_FORBIDDEN.matcher(trimmed).find()) {
            throw new BusinessException(400, "调整要求包含不支持的符号");
        }
        return trimmed.replaceAll("[\\s\\u3000]+", " ");
    }

    /**
     * 从调整要求中解析目标书目数量；未提及数量返回 null（保持当前数量）。
     * 支持绝对数量（增加至 12 本 / 补到 12 本 / 改成 5 本 / 保留四本）、
     * 整句只给数量（12本）与相对数量（减少两本 / 增加 2 本）；
     * 结果可能越界，由调用方按 4-12 统一校验并拒绝。
     */
    public static Integer extractTargetCount(String instruction, int currentCount) {
        if (instruction == null || instruction.isBlank()) {
            return null;
        }
        Matcher absolute = COUNT_ABSOLUTE.matcher(instruction);
        if (absolute.find()) {
            return parseCountToken(absolute.group(1));
        }
        Matcher bare = COUNT_BARE.matcher(instruction);
        if (bare.matches()) {
            return parseCountToken(bare.group(1));
        }
        Matcher delta = COUNT_DELTA.matcher(instruction);
        if (delta.find()) {
            Integer amount = parseCountToken(delta.group(2));
            if (amount == null) {
                return null;
            }
            String verb = delta.group(1);
            boolean decrease = verb.startsWith("减") || verb.startsWith("删") || verb.startsWith("去")
                    || verb.startsWith("移") || verb.startsWith("少");
            return decrease ? currentCount - amount : currentCount + amount;
        }
        return null;
    }

    /**
     * 调整要求是否只涉及数量（如「增加至12本」「帮我补到12本」）。
     * 此时不能用这句数量要求去做主题语义召回，应沿用原主题或常驻推荐候选池。
     */
    public static boolean isCountOnlyInstruction(String instruction) {
        if (instruction == null || instruction.isBlank()) {
            return false;
        }
        String rest = COUNT_ABSOLUTE.matcher(instruction).replaceAll("");
        rest = COUNT_DELTA.matcher(rest).replaceAll("");
        rest = COUNT_FILLER.matcher(rest).replaceAll("");
        rest = rest.replaceAll("[\\s，。,.!?！？；;：:、]+", "");
        return rest.isEmpty();
    }

    /**
     * 判断调整要求是否显式提到「已读/读过」：正向返回 true，排除返回 false，未提及返回 null（沿用原设置）。
     */
    public static Boolean includeReadIntent(String instruction) {
        if (instruction == null || instruction.isBlank()) {
            return null;
        }
        if (INCLUDE_READ_NEGATIVE.matcher(instruction).find()) {
            return false;
        }
        if (INCLUDE_READ_POSITIVE.matcher(instruction).find()) {
            return true;
        }
        return null;
    }

    private static Integer parseCountToken(String token) {
        if (token == null || token.isBlank()) {
            return null;
        }
        if (token.chars().allMatch(Character::isDigit)) {
            try {
                return Integer.parseInt(token);
            } catch (NumberFormatException e) {
                return null;
            }
        }
        return parseChineseCount(token);
    }

    /** 解析中文数量（一~九、两、十~九十九）；无法解析返回 null 由调用方忽略 */
    private static Integer parseChineseCount(String token) {
        if (token == null || token.isEmpty() || token.length() > MAX_CN_LEN) {
            return null;
        }
        int tenIndex = token.indexOf('十');
        if (tenIndex < 0) {
            if (token.length() != 1) {
                return null;
            }
            char c = token.charAt(0);
            if (c == '两') {
                return 2;
            }
            int digit = CN_DIGITS.indexOf(c);
            return digit > 0 ? digit : null;
        }
        int tens = 1;
        if (tenIndex > 0) {
            tens = CN_DIGITS.indexOf(token.charAt(0));
            if (tens <= 0) {
                return null;
            }
        }
        int ones = 0;
        if (tenIndex < token.length() - 1) {
            ones = CN_DIGITS.indexOf(token.charAt(tenIndex + 1));
            if (ones < 0) {
                return null;
            }
        }
        return tens * TEN + ones;
    }

    /**
     * 转义 LIKE 通配符：主题里的 % 与 _ 只能按字面匹配，不能扩大馆藏关键词召回范围。
     */
    public static String escapeLike(String keyword) {
        if (keyword == null) {
            return null;
        }
        return keyword.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }
}
