package com.library.ai.chat.support;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 思维链标签过滤器单测：跨分片标签识别，以及 emoji 代理对不被切分。
 * <p>
 * 代理对被切到两个 delta 里时，每个孤立代理项在 SSE 逐片 UTF-8 编码时都会变成 "?"，
 * 一个 emoji 就显示成 "??"——这正是回执回复末尾出现问号的根因。
 */
class ThinkTagStreamFilterTest {

    private static boolean hasLoneSurrogate(String text) {
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (Character.isHighSurrogate(c)
                    && (i + 1 >= text.length() || !Character.isLowSurrogate(text.charAt(i + 1)))) {
                return true;
            }
            if (Character.isLowSurrogate(c)
                    && (i == 0 || !Character.isHighSurrogate(text.charAt(i - 1)))) {
                return true;
            }
        }
        return false;
    }

    @Test
    @DisplayName("单字符分片流式输出含 emoji 的正文：每片都没有孤立代理项，拼接结果与原文一致")
    void singleCharChunksKeepSurrogatePairsWhole() {
        String text = "《三体全集典藏版》（ISBN9789900275015）——已借出，请按时到服务台取书\uD83D\uDCDA\n"
                + "《三体·地球往事》（ISBN9787536692930）——已借出，请按时到服务台取书\uD83D\uDCDA\n以上。";
        ThinkTagStreamFilter filter = new ThinkTagStreamFilter(t -> { });
        StringBuilder output = new StringBuilder();
        for (int i = 0; i < text.length(); i++) {
            String piece = filter.feed(String.valueOf(text.charAt(i)));
            assertThat(hasLoneSurrogate(piece)).as("第 %d 个字符分片产生了孤立代理项", i).isFalse();
            output.append(piece);
        }
        String tail = filter.flush();
        assertThat(hasLoneSurrogate(tail)).isFalse();
        output.append(tail);

        assertThat(output.toString()).isEqualTo(text);
    }

    @Test
    @DisplayName("两字符与三字符分片同样不切分代理对")
    void variedChunkSizesKeepSurrogatePairsWhole() {
        String text = "已借出，请按时到服务台取书\u2713 与 \uD83D\uDCDA 及 \uD83C\uDF89 结尾说明。";
        for (int step : new int[]{2, 3, 4}) {
            ThinkTagStreamFilter filter = new ThinkTagStreamFilter(t -> { });
            StringBuilder output = new StringBuilder();
            for (int i = 0; i < text.length(); i += step) {
                String piece = filter.feed(text.substring(i, Math.min(text.length(), i + step)));
                assertThat(hasLoneSurrogate(piece)).as("分片步长 %d 产生了孤立代理项", step).isFalse();
                output.append(piece);
            }
            output.append(filter.flush());
            assertThat(output.toString()).isEqualTo(text);
        }
    }

    @Test
    @DisplayName("跨分片的 <think> 标签可识别：标签内走思维链回调，正文只保留标签外文本")
    void routesSplitThinkTags() {
        List<String> thoughts = new ArrayList<>();
        ThinkTagStreamFilter filter = new ThinkTagStreamFilter(thoughts::add);
        StringBuilder body = new StringBuilder();
        for (String chunk : List.of("开头<thi", "nk>先想", "一想</thi", "nk>正文\u2705结束")) {
            body.append(filter.feed(chunk));
        }
        body.append(filter.flush());

        assertThat(body.toString()).isEqualTo("开头正文\u2705结束");
        assertThat(String.join("", thoughts)).isEqualTo("先想一想");
    }

    @Test
    @DisplayName("流结束冲刷：短文本残留在缓冲中，flush 时返回，不丢字")
    void flushReturnsPendingText() {
        ThinkTagStreamFilter filter = new ThinkTagStreamFilter(t -> { });
        assertThat(filter.feed("尾部")).isEmpty();
        assertThat(filter.flush()).isEqualTo("尾部");
    }

    @Test
    @DisplayName("截断在半个 emoji 上：flush 丢弃孤立高代理项，不产生 ?")
    void flushDropsTruncatedHighSurrogate() {
        ThinkTagStreamFilter filter = new ThinkTagStreamFilter(t -> { });
        filter.feed("截断\uD83D");
        assertThat(filter.flush()).isEqualTo("截断");
    }
}
