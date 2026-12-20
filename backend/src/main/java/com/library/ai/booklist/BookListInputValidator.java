package com.library.ai.booklist;

import com.library.common.BookListLimits;
import com.library.common.exception.BusinessException;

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
     * 转义 LIKE 通配符：主题里的 % 与 _ 只能按字面匹配，不能扩大馆藏关键词召回范围。
     */
    public static String escapeLike(String keyword) {
        if (keyword == null) {
            return null;
        }
        return keyword.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }
}
