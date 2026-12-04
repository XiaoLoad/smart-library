package com.library.ai.dto;

import com.library.ai.chat.entity.AiMessage;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Data;

import java.util.List;

/**
 * AI 消息列表（游标分页）。
 */
@Data
@Schema(description = "AI 消息列表（游标分页，仅返回可见消息）")
public class AiMessagePageVo {
    @Schema(description = "当前页消息（按 id 升序）")
    private List<AiMessage> list;
    @Schema(description = "该会话可见消息总数")
    private int total;
    @Schema(description = "是否可能还有更早的消息")
    private boolean hasMore;
}
