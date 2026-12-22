package com.library.ai.chat.support;

import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 模型输出消毒工具（从 AiService 迁出，纯函数无状态）。
 * <p>
 * 剔除模型误输出到回答正文中的工具调用痕迹与推理旁白：
 * <ol>
 *   <li>函数调用特殊标记（FunctionCallBegin/End、tool_call 标签）</li>
 *   <li>内容为工具调用 JSON/函数名的围栏代码块</li>
 *   <li>独立成行的工具函数调用语句</li>
 *   <li>M9 推理旁白：正文以英文开头的内部规划段</li>
 * </ol>
 * 最后压缩多余空行。
 */
public final class ModelOutputSanitizer {

    private ModelOutputSanitizer() {
    }

    /**
     * 已注册的全部工具名（与 CommonTools/ReaderTools/AdminTools 的 @Tool 方法名保持一致），
     * 用于识别模型误输出到回答正文中的工具调用代码。
     * ModelOutputSanitizerTest 按工具类上的注解逐个核对：新增工具不在这里登记，
     * 模型漏写进正文的调用语句就会原样留给用户。
     */
    private static final List<String> TOOL_NAMES = List.of(
            // CommonTools：读者与管理员都注册
            "queryCategories", "queryBooks", "semanticSearchBooks", "queryHotBooks", "queryAnnouncements",
            "searchLibraryRules",
            // ReaderTools
            "queryMyBorrows", "queryMyFines", "queryBorrowQuota", "queryMyNotifications",
            "recommendBooks", "generateBookList", "adjustBookListDraft", "saveBookListDraft",
            "applyBorrow", "renewMyBorrow", "requestReturn", "cancelMyBorrow",
            // AdminTools
            "adminQueryBorrows", "adminQueryFines", "adminQueryUsers", "adminQueryStats", "adminQueryAnalytics",
            "adminCounterProcess", "adminCounterProcessBatch", "adminUrgeOverdue", "adminCancelPickup");

    /** 围栏代码块（``` ... ```） */
    private static final Pattern FENCED_BLOCK = Pattern.compile("```[\\s\\S]*?```");

    /** 独立成行的工具函数调用，如 queryBooks(keyword="哲学") */
    private static final Pattern STANDALONE_CALL =
            Pattern.compile("^\\s*([a-zA-Z_]\\w*)\\s*\\(.*\\)\\s*;?\\s*$");

    /** 完整的 <tag>...</tag> 思维链段（含空白），用于落库前的正文消毒 */
    private static final Pattern THINK_BLOCK =
            Pattern.compile("(?s)<(?:think|thinking|reason|reasoning|thought)>[\\s\\S]*?</(?:think|thinking|reason|reasoning|thought)>\\s*");

    public static String stripToolCallArtifacts(String text) {
        return stripToolCallArtifacts(text, true);
    }

    /**
     * @param stripLeadingNarration 是否执行第 5 步（M9 推理旁白剔除）。回答按内联卡片分段消毒时，
     *                              只有整篇的开头一段传 true：该步骤会剥掉开头到第一个中文字符之前的英文，
     *                              后续段若以英文书名、「ISBN 978…」开头会被误删
     */
    public static String stripToolCallArtifacts(String text, boolean stripLeadingNarration) {
        if (text == null || text.isBlank()) {
            return text;
        }
        String s = text;
        // 0. 完整思维链标签段（<think>...</think> 等）：兜底剔除未流式截获的残留
        s = THINK_BLOCK.matcher(s).replaceAll("");
        // 1. 特殊函数调用标记
        s = s.replaceAll("(?s)<\\|?FunctionCallBegin\\|?>.*?<\\|?FunctionCallEnd\\|?>", "");
        s = s.replaceAll("(?s)</?tool_call>", "");
        // 2. 工具调用代码块
        Matcher m = FENCED_BLOCK.matcher(s);
        StringBuilder sb = new StringBuilder();
        while (m.find()) {
            String block = m.group();
            if (looksLikeToolCallCode(block)) {
                m.appendReplacement(sb, "");
            } else {
                m.appendReplacement(sb, Matcher.quoteReplacement(block));
            }
        }
        m.appendTail(sb);
        s = sb.toString();
        // 3. 独立成行的工具函数调用
        StringBuilder lineOut = new StringBuilder();
        for (String line : s.split("\n", -1)) {
            Matcher lm = STANDALONE_CALL.matcher(line);
            if (lm.matches() && TOOL_NAMES.contains(lm.group(1))) {
                continue;
            }
            lineOut.append(line).append('\n');
        }
        s = lineOut.toString();
        // 4. 压缩 3+ 连续换行为 2 个，去掉首尾空白
        s = s.replaceAll("\\n{3,}", "\n\n").trim();
        // 5. M9 推理旁白剔除：部分模型（thinkingEnabled=false 的 DeepSeek 等）把内部规划
        //    以英文句子混在正文开头（"I'll first verify... processing the returns.两条记录都..."）。
        //    仅处理「正文以英文开头」的情况：剥掉开头至第一个 CJK 字符之前的英文推理段。
        //    正文以中文开头时不做任何处理——中英混排的正常回答（如书名 ISBN）不受影响。
        if (stripLeadingNarration && !s.isEmpty() && isAsciiLetter(s.charAt(0))) {
            int cjk = firstCjkIndex(s);
            if (cjk > 0) {
                s = s.substring(cjk).trim();
            }
        }
        return s;
    }

    /** ASCII 字母判定（推理旁白剔除的触发条件） */
    private static boolean isAsciiLetter(char c) {
        return (c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z');
    }

    /** 第一个 CJK 字符（含中文标点）的下标；无则 -1 */
    private static int firstCjkIndex(String s) {
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if ((c >= 0x4E00 && c <= 0x9FFF) || (c >= 0x3000 && c <= 0x303F)
                    || (c >= 0xFF00 && c <= 0xFFEF)) {
                return i;
            }
        }
        return -1;
    }

    /** 判断围栏代码块内容是否为工具调用代码（工具名 / 函数调用 JSON 特征） */
    private static boolean looksLikeToolCallCode(String block) {
        String lower = block.toLowerCase();
        for (String name : TOOL_NAMES) {
            if (lower.contains(name.toLowerCase())) {
                return true;
            }
        }
        boolean jsonLike = lower.contains("{") && (lower.contains("\"arguments\"") || lower.contains("\"tool\""));
        return jsonLike || lower.contains("function_call") || lower.contains("tool_call");
    }
}
