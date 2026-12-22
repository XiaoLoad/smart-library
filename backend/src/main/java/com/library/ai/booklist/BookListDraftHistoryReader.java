package com.library.ai.booklist;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.library.ai.chat.entity.AiMessage;

import java.util.List;

/**
 * 从会话历史消息的工具快照中读取最近一份 AI 书单草稿 ID（纯函数）。
 * <p>
 * 工具调用的完整返回值只存在于当轮请求记忆、不跨轮落库，下一轮模型看不到 draftId；
 * 服务端从激活分支历史的 assistant 消息 tool_snapshots 中找回最近一份书单预览草稿 ID，
 * 注入系统提示词并交给书单工具自动定位，避免用户说「保存这份书单」时模型称找不到草稿。
 */
public final class BookListDraftHistoryReader {

    private static final String BOOKLIST_PREVIEW_TYPE = "booklist_preview";

    private BookListDraftHistoryReader() {
    }

    /**
     * @param history      会话历史消息（按时间升序；含 hidden 机制消息也不影响，其无快照）
     * @param objectMapper JSON 解析器
     * @return 最近一份书单预览快照里的 draftId；没有或快照损坏返回 null
     */
    public static Long latestDraftId(List<AiMessage> history, ObjectMapper objectMapper) {
        if (history == null || history.isEmpty() || objectMapper == null) {
            return null;
        }
        for (int i = history.size() - 1; i >= 0; i--) {
            AiMessage message = history.get(i);
            if (message == null) {
                continue;
            }
            Long draftId = latestDraftIdInSnapshots(message.getToolSnapshots(), objectMapper);
            if (draftId != null) {
                return draftId;
            }
        }
        return null;
    }

    private static Long latestDraftIdInSnapshots(String snapshotsJson, ObjectMapper objectMapper) {
        if (snapshotsJson == null || snapshotsJson.isBlank()) {
            return null;
        }
        try {
            JsonNode array = objectMapper.readTree(snapshotsJson);
            if (array == null || !array.isArray()) {
                return null;
            }
            for (int i = array.size() - 1; i >= 0; i--) {
                JsonNode record = array.get(i);
                if (record == null || !BOOKLIST_PREVIEW_TYPE.equals(record.path("type").asText())) {
                    continue;
                }
                Long draftId = toLong(record.path("data").path("draftId"));
                if (draftId != null) {
                    return draftId;
                }
            }
        } catch (Exception e) {
            // 单条快照损坏时跳过，继续从更早消息里找
            return null;
        }
        return null;
    }

    private static Long toLong(JsonNode node) {
        if (node == null || node.isNull() || node.isMissingNode()) {
            return null;
        }
        try {
            if (node.isNumber()) {
                return node.asLong();
            }
            if (node.isTextual()) {
                String text = node.asText("").trim();
                return text.isEmpty() ? null : Long.parseLong(text);
            }
        } catch (NumberFormatException ignored) {
            // 非法数字按缺失处理
        }
        return null;
    }
}
