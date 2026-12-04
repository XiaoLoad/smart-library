package com.library.ai.chat.entity;

import lombok.Data;
import java.time.LocalDateTime;

/**
 * AI 会话实体（对应 ai_conversations 表）。
 */
@Data
public class AiConversation {
    /** 主键 */
    private Long id;
    /** 所属用户 ID */
    private Long userId;
    /** 会话标题（首条消息截断生成） */
    private String title;
    /** 会话使用的模型标识 */
    private String model;
    /** 会话状态：1 正常 / 0 已删除（软删，历史记录保留） */
    private Integer status;
    /** 写操作权限档位：confirm=逐笔确认 / batch=批量授权 / auto=自动执行（仅管理员） */
    private String permissionMode;
    private LocalDateTime createTime;
}
