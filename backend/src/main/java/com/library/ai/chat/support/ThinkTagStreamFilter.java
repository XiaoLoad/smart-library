package com.library.ai.chat.support;

import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 正文流中的思维链标签过滤器（有状态，单次回复生命周期）。
 * <p>
 * 部分本地模型/网关不返回 reasoning_content 字段，而是把思维链以 {@code <think>...</think>}
 * 包裹在正文流中输出。流式增量可能把标签拆在任意两个分片里，因此跨分片缓冲：
 * 常态直通；遇到可能是标签开头的尾部残片时暂存，等下一分片拼接后判定；
 * 进入标签后把内容回调给思维链监听器，直到遇到闭合标签；正文只保留标签外文本。
 * <p>
 * 回退切分按字符数计算，但 emoji 等增补平面字符在 Java 里占两个 char（代理对）：
 * 切在两个代理项中间会让前后两片各带一个孤立代理项，SSE 逐片 UTF-8 编码时
 * 孤立代理项会被替换成 "?"（一个 emoji 变成 "??"）。因此切分点落在代理对中间时
 * 回退一位，把整个代理对留给同一片。
 */
public final class ThinkTagStreamFilter {

    /** 思维链开标签族，兼容常见变体（与 {@link ModelOutputSanitizer} 的标签清单一致） */
    private static final Pattern THINK_OPEN_TAG = Pattern.compile("<(think|thinking|reason|reasoning|thought)>");
    /** 思维链闭合标签族 */
    private static final Pattern THINK_CLOSE_TAG = Pattern.compile("</(?:think|thinking|reason|reasoning|thought)>");
    /** 需要暂存等待下一分片的最大尾部长度：按标签族里最长的字面长度（</reasoning>）计算 */
    private static final int MAX_TAG_LEN = "</reasoning>".length();

    /** 思维链内容回调（由调用方转发为 SSE thinking 事件） */
    private final Consumer<String> thinkingListener;
    /** true = 当前处于标签内（思维链），false = 正文直通 */
    private boolean inThink = false;
    /** 跨分片缓冲：可能是未完标签开头的尾部字符，或切分时留住的高代理项 */
    private String pending = "";

    public ThinkTagStreamFilter(Consumer<String> thinkingListener) {
        this.thinkingListener = thinkingListener;
    }

    /** 喂入一个正文增量，返回应作为正文（delta）发出的部分；思维链部分直接回调监听器 */
    public String feed(String chunk) {
        if (chunk == null || chunk.isEmpty()) {
            return "";
        }
        StringBuilder out = new StringBuilder();
        String buf = pending + chunk;
        pending = "";
        int i = 0;
        while (i < buf.length()) {
            if (inThink) {
                int close = findTag(buf, i, true);
                if (close >= 0) {
                    emitThinking(buf.substring(i, close));
                    i = close + endTagLen(buf, close);
                    inThink = false;
                } else {
                    // 标签未闭合：尾部可能是 "</thi" 残片，留待下个分片；切分点不拆代理对
                    int hold = holdbackLen(buf, i);
                    int emitUpTo = safeCut(buf, i, Math.max(i, buf.length() - hold));
                    if (emitUpTo > i) {
                        emitThinking(buf.substring(i, emitUpTo));
                    }
                    pending = buf.substring(emitUpTo);
                    i = buf.length();
                }
            } else {
                int open = findTag(buf, i, false);
                if (open >= 0) {
                    out.append(buf, i, open);
                    i = open + openTagLen(buf, open);
                    inThink = true;
                } else {
                    // 尾部可能是 "<thi" 残片，留待下个分片判定；切分点不拆代理对
                    int hold = holdbackLen(buf, i);
                    int emitUpTo = safeCut(buf, i, Math.max(i, buf.length() - hold));
                    out.append(buf, i, emitUpTo);
                    pending = buf.substring(emitUpTo);
                    i = buf.length();
                }
            }
        }
        return out.toString();
    }

    /**
     * 流结束时冲刷缓冲：把 pending 中残留的正文增量返回（此时不可能再有标签开头，
     * 残片是普通文本），或标签内残留以思维链回调。必须在 onCompleteResponse 调用，
     * 否则末尾字符会滞留在缓冲中丢失。
     */
    public String flush() {
        if (pending.isEmpty()) {
            return "";
        }
        String rest = pending;
        pending = "";
        // 模型输出被中途截断时末尾可能只剩半个增补平面字符（孤立高代理项）：
        // 原样发出会在 UTF-8 编码时变成 "?"，直接丢弃
        if (!rest.isEmpty() && Character.isHighSurrogate(rest.charAt(rest.length() - 1))) {
            rest = rest.substring(0, rest.length() - 1);
        }
        if (inThink) {
            emitThinking(rest);
            return "";
        }
        return rest;
    }

    private void emitThinking(String text) {
        if (text == null || text.isEmpty()) {
            return;
        }
        if (thinkingListener != null) {
            thinkingListener.accept(text);
        }
    }

    /** 从 from 开始查找下一个思维链开/闭标签，返回下标或 -1（跳过 pending 逻辑由调用方保证 buf 完整性） */
    private int findTag(String s, int from, boolean closing) {
        Matcher m = (closing ? THINK_CLOSE_TAG : THINK_OPEN_TAG).matcher(s).region(from, s.length());
        return m.find() ? m.start() : -1;
    }

    private int openTagLen(String s, int at) {
        Matcher m = THINK_OPEN_TAG.matcher(s).region(at, s.length());
        return m.find() && m.start() == at ? m.group().length() : 0;
    }

    private int endTagLen(String s, int at) {
        Matcher m = THINK_CLOSE_TAG.matcher(s).region(at, s.length());
        return m.find() && m.start() == at ? m.group().length() : 0;
    }

    /**
     * 需要暂存等待下一分片的最大尾部长度：闭标签族最长是 </reasoning>（12 个字符），
     * 固定取 11 会让分片恰好断在 "</reasoni" 时把半个闭合标签当正文发出，这里按最长标签取
     */
    private int holdbackLen(String s, int from) {
        return Math.min(MAX_TAG_LEN - 1, s.length() - from);
    }

    /**
     * 安全切分点：若切点落在高、低代理项之间（切点前是孤立高代理项、切点处是低代理项），
     * 回退一位把整个代理对留在同一片，避免孤立代理项被逐片 UTF-8 编码成 "?"
     */
    private int safeCut(String s, int from, int cut) {
        if (cut > from && cut < s.length()
                && Character.isHighSurrogate(s.charAt(cut - 1))
                && Character.isLowSurrogate(s.charAt(cut))) {
            return cut - 1;
        }
        return cut;
    }
}
