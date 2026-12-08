package com.library.ai.chat.support;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 助手回答的版面计算（纯函数无状态，从 AiService 的落库逻辑中抽出，便于单测）。
 * <p>
 * 一次回答常由多轮模型输出组成：模型写一段正文、调用一个工具，工具返回由前端渲染成内联卡片。
 * 这里定出每张卡片排在回答的什么位置，把正文按位置切成若干段，逐段消毒后用空行拼回，
 * 并换算每张卡片在最终正文里的偏移：
 * <ul>
 *   <li>卡片位置：模型在回答里写出引用标记（如 [卡片 c1]）的位置——卡片出现在哪由模型决定。
 *       整轮一个标记都没写时，全部退回「调用工具时正文已写到的位置」</li>
 *   <li>出哪些卡片：模型只要点名了任意一张，没点名的就不出卡片——那是它探路或被后续查询取代的结果，
 *       不是忘了写。模型常在动笔之前就把几次查询做完，这些卡片按调用时机排会全堆在回答开头。
 *       一张都没点名说明模型没按约定写，全部按调用时机兜底。
 *       例外是必须让用户看到的卡片（授权卡）：没被点名也不隐藏，排到回答末尾</li>
 *   <li>句末吸附：位置落在句子中间时挪到这句句末。模型常在一句话说到一半时调用工具，
 *       按调用时机落位会把句子从中间切开</li>
 *   <li>anchor：最终正文里的偏移。前端据此把正文切成文本段，卡片插在对应位置；
 *       实时流式与历史回放共用同一套偏移，刷新前后版面一致</li>
 *   <li>段与段之间至少隔一个空行：模型常在调用工具前不换行，直接拼接会让两段文字连成一句</li>
 * </ul>
 * 前端 utils/messageSegments.js 的 buildSegments 是流式版本：流式期间只认引用标记，标记写法与句末吸附需两边同步；
 * 兜底版面等流结束时由这里算好，随 layout 事件下发。
 */
public final class AnswerLayout {

    /** 段落之间的间隔 */
    private static final String PARAGRAPH_BREAK = "\n\n";
    /** 引用标记：[卡片 c1]。兼容全角括号、冒号、省略 c 及其大小写 */
    private static final Pattern CARD_REF = Pattern.compile("[\\[【]\\s*卡片\\s*[:：]?\\s*[cC]?\\s*(\\d+)\\s*[\\]】]");
    /** 句末标点（英文标点是否算数另有判断，见 isSentenceEnd） */
    private static final String SENTENCE_END = "。！？；：….!?;:";
    /** 句末标点之后常跟的收尾符号 */
    private static final String CLOSERS = "”’」』）)》\"'";

    private AnswerLayout() {
    }

    /** 卡片没被模型点名时的去向 */
    public enum Fallback {
        /** 按调用工具时的位置排 */
        CALL_SITE,
        /** 排到回答末尾：用户必须看得到的卡片，不能因为没被点名就隐藏 */
        END,
        /** 不出卡片：模型点了名别的卡片，没点它就是没打算展示 */
        DROP
    }

    /**
     * 一张待排位的卡片。
     *
     * @param id       卡片编号（如 c1），模型在回答里用 [卡片 c1] 引用它；没有编号的卡片只能按兜底规则排
     * @param anchor   调用工具时正文已有的字符数（原文坐标）
     * @param fallback 模型没点它时的去向（见类注释「出哪些卡片」）
     */
    public record Card(String id, int anchor, Fallback fallback) {
        public Card(String id, int anchor) {
            this(id, anchor, Fallback.CALL_SITE);
        }

        /** @param fallback true 按调用时机排，false 不出卡片 */
        public Card(String id, int anchor, boolean fallback) {
            this(id, anchor, fallback ? Fallback.CALL_SITE : Fallback.DROP);
        }

        /** 没被点名时排到回答末尾的卡片 */
        public static Card trailing(String id) {
            return new Card(id, 0, Fallback.END);
        }
    }

    /**
     * 一次版面计算的结果。
     *
     * @param content    最终正文（已去掉引用标记、已消毒、已拼接）
     * @param anchors    每张卡片在 content 中的偏移，顺序与入参 cards 一致；不出卡片的是 -1
     * @param referenced 每张卡片是否被模型引用，顺序与入参 cards 一致（用于观察模型对引用写法的遵循情况）
     * @param order      出卡片的展示顺序（cards 的下标，不出的不在其中）。偏移相同的卡片——同一轮并行调用，
     *                    或引用标记写在相邻两行——被引用的按引用出现的先后，其余按到达先后
     */
    public record Result(String content, List<Integer> anchors, List<Boolean> referenced, List<Integer> order) {
    }

    /** 单段正文的消毒函数 */
    @FunctionalInterface
    public interface PartSanitizer {
        /**
         * @param part    这一段原始正文
         * @param leading 是否为整篇的开头一段
         * @return 消毒后的正文
         */
        String apply(String part, boolean leading);
    }

    /**
     * @param rawAnswer 本轮流式输出的全部正文（未消毒、含引用标记，与前端收到的 delta 拼接结果一致）
     * @param cards     本轮会出卡片的工具结果，按到达先后排列
     * @param sanitizer 单段正文的消毒函数
     */
    public static Result build(String rawAnswer, List<Card> cards, PartSanitizer sanitizer) {
        String raw = rawAnswer == null ? "" : rawAnswer;
        List<Card> list = cards == null ? List.of() : cards;
        int n = list.size();

        // 1) 摘掉引用标记，记下每个编号首次出现的位置与先后；保留标记在原文里的范围，用来换算调用时机的偏移
        Map<String, Integer> refAt = new HashMap<>();
        Map<String, Integer> refRank = new HashMap<>();
        List<int[]> marks = new ArrayList<>();
        StringBuilder stripped = new StringBuilder();
        Matcher m = CARD_REF.matcher(raw);
        int last = 0;
        while (m.find()) {
            stripped.append(raw, last, m.start());
            marks.add(new int[]{m.start(), m.end()});
            String id = m.group(1);
            if (refAt.putIfAbsent(id, stripped.length()) == null) {
                refRank.put(id, refRank.size());
            }
            last = m.end();
        }
        stripped.append(raw, last, raw.length());
        String body = stripped.toString();

        // 2) 定位：引用处优先；没被点名的按兜底规则——调用工具时的位置，或回答末尾（授权卡）。都做句末吸附
        int[] at = new int[n];
        int[] rank = new int[n];
        boolean[] referenced = new boolean[n];
        for (int i = 0; i < n; i++) {
            Card card = list.get(i);
            String id = card.id() == null ? null : card.id().replaceAll("\\D", "");
            Integer ref = id == null ? null : refAt.get(id);
            referenced[i] = ref != null;
            rank[i] = ref != null ? refRank.get(id) : Integer.MAX_VALUE;
            at[i] = snapForward(body, ref != null ? ref
                    : card.fallback() == Fallback.END ? body.length() : toStripped(marks, card.anchor()));
        }

        // 3) 出哪些卡片：模型点名了任意一张，没点名又不兜底的就不出
        boolean modelPlaces = false;
        for (boolean ref : referenced) {
            modelPlaces |= ref;
        }
        List<Integer> order = new ArrayList<>(n);
        for (int i = 0; i < n; i++) {
            if (referenced[i] || !modelPlaces || list.get(i).fallback() != Fallback.DROP) {
                order.add(i);
            }
        }
        order.sort((a, b) -> at[a] != at[b] ? Integer.compare(at[a], at[b])
                : rank[a] != rank[b] ? Integer.compare(rank[a], rank[b]) : Integer.compare(a, b));

        Integer[] anchors = new Integer[n];
        java.util.Arrays.fill(anchors, -1);
        StringBuilder out = new StringBuilder();
        int cursor = 0;
        // leading：整篇的第一段内容尚未出现（前面的段都是空白），M9 推理旁白剔除只对它生效
        boolean leading = true;
        for (int k : order) {
            int end = Math.max(cursor, at[k]);
            leading = appendPart(out, sanitizer.apply(body.substring(cursor, end), leading), leading);
            anchors[k] = out.length();
            cursor = end;
        }
        appendPart(out, sanitizer.apply(body.substring(cursor), leading), leading);
        List<Boolean> refs = new ArrayList<>(n);
        for (boolean r : referenced) {
            refs.add(r);
        }
        return new Result(out.toString(), List.of(anchors), List.copyOf(refs), List.copyOf(order));
    }

    /**
     * 正文里是否有指向这张卡片的引用标记。流式期间用它判断「模型是否点名要展示某张卡片」。
     */
    public static boolean references(String text, String cardId) {
        if (text == null || cardId == null) {
            return false;
        }
        String digits = cardId.replaceAll("\\D", "");
        Matcher m = CARD_REF.matcher(text);
        while (!digits.isEmpty() && m.find()) {
            if (m.group(1).equals(digits)) {
                return true;
            }
        }
        return false;
    }

    /**
     * 句末吸附：把偏移挪到它所在那句话的句末。偏移已在句子分界上则不动；
     * 往后找不到句末标点时贴到正文末尾。
     */
    static int snapForward(String text, int at) {
        int a = Math.max(0, Math.min(at, text.length()));
        if (isBoundary(text, a)) {
            return a;
        }
        for (int i = a; i < text.length(); i++) {
            if (text.charAt(i) == '\n') {
                return i + 1;
            }
            if (isSentenceEnd(text, i)) {
                int end = i + 1;
                while (end < text.length() && CLOSERS.indexOf(text.charAt(end)) >= 0) {
                    end++;
                }
                return end;
            }
        }
        return text.length();
    }

    /** 偏移是否已在句子分界上：正文开头、紧跟换行，或前面（跳过空白）是句末标点或收尾符号 */
    private static boolean isBoundary(String text, int at) {
        if (at <= 0) {
            return true;
        }
        int j = at - 1;
        while (j >= 0 && (text.charAt(j) == ' ' || text.charAt(j) == '\t')) {
            j--;
        }
        if (j >= 0 && text.charAt(j) == '\n') {
            return true;
        }
        int i = at - 1;
        while (i >= 0 && Character.isWhitespace(text.charAt(i))) {
            i--;
        }
        return i >= 0 && (isSentenceEnd(text, i) || CLOSERS.indexOf(text.charAt(i)) >= 0);
    }

    /**
     * 是否句末标点。英文的 . ! ? ; : 要后面跟空白或结尾才算——否则 http:// 里的冒号、
     * 检索串里的问号会被当成句末，卡片插进链接中间
     */
    private static boolean isSentenceEnd(String text, int i) {
        char c = text.charAt(i);
        if (c < 0x80) {
            return SENTENCE_END.indexOf(c) >= 0
                    && (i == text.length() - 1 || Character.isWhitespace(text.charAt(i + 1)));
        }
        return SENTENCE_END.indexOf(c) >= 0;
    }

    /** 原文里的偏移 → 摘掉标记后的偏移（落在标记内部时对齐到标记开头） */
    private static int toStripped(List<int[]> marks, int rawIdx) {
        int shift = 0;
        for (int[] mark : marks) {
            if (mark[1] <= rawIdx) {
                shift += mark[1] - mark[0];
            } else if (mark[0] < rawIdx) {
                shift += rawIdx - mark[0];
            }
        }
        return rawIdx - shift;
    }

    /** 追加一段消毒后的正文，空白段跳过。返回追加后「整篇开头」是否仍未出现 */
    private static boolean appendPart(StringBuilder out, String part, boolean leading) {
        if (part == null || part.isBlank()) {
            return leading;
        }
        if (out.length() > 0 && !endsWithBreak(out)) {
            out.append(PARAGRAPH_BREAK);
        }
        out.append(part);
        return false;
    }

    private static boolean endsWithBreak(StringBuilder out) {
        return out.length() >= 2 && out.charAt(out.length() - 1) == '\n' && out.charAt(out.length() - 2) == '\n';
    }
}
