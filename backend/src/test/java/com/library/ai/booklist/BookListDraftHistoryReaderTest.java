package com.library.ai.booklist;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.library.ai.chat.entity.AiMessage;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 历史工具快照读取书单草稿 ID 的单测：跨轮对话模型看不到工具返回值，
 * 服务端需从最近一条书单预览快照里找回 draftId。
 */
class BookListDraftHistoryReaderTest {

    private final ObjectMapper objectMapper = new ObjectMapper();

    private AiMessage message(String role, String snapshots) {
        AiMessage m = new AiMessage();
        m.setRole(role);
        m.setToolSnapshots(snapshots);
        return m;
    }

    @Test
    @DisplayName("多轮历史：取最近一条消息里的书单预览快照 draftId")
    void returnsLatestDraftIdAcrossMessages() {
        List<AiMessage> history = List.of(
                message("user", null),
                message("assistant", """
                        [{"tool":"generateBookList","type":"booklist_preview",
                          "data":{"draftId":88,"revision":1,"title":"旧书单"}}]"""),
                message("assistant", """
                        [{"tool":"queryBooks","type":"book_grid","data":{"items":[]}},
                         {"tool":"adjustBookListDraft","type":"booklist_preview",
                          "data":{"draftId":88,"revision":2,"title":"新书单"}}]"""),
                message("assistant", null));

        assertThat(BookListDraftHistoryReader.latestDraftId(history, objectMapper)).isEqualTo(88L);
    }

    @Test
    @DisplayName("无书单快照、快照损坏或非书单类型：返回 null，不抛异常")
    void returnsNullWhenNoUsableSnapshot() {
        List<AiMessage> history = List.of(
                message("user", "not-json"),
                message("assistant", """
                        [{"tool":"queryBooks","type":"book_grid","data":{"items":[]}}]"""),
                message("assistant", "{broken"));

        assertThat(BookListDraftHistoryReader.latestDraftId(history, objectMapper)).isNull();
        assertThat(BookListDraftHistoryReader.latestDraftId(null, objectMapper)).isNull();
        assertThat(BookListDraftHistoryReader.latestDraftId(history, null)).isNull();
    }

    @Test
    @DisplayName("快照 draftId 为字符串数字：也能解析")
    void parsesStringDraftId() {
        List<AiMessage> history = List.of(message("assistant", """
                [{"tool":"generateBookList","type":"booklist_preview",
                  "data":{"draftId":"123","revision":1}}]"""));

        assertThat(BookListDraftHistoryReader.latestDraftId(history, objectMapper)).isEqualTo(123L);
    }
}
