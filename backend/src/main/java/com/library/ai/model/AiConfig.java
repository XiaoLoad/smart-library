package com.library.ai.model;

import com.library.ops.service.LibraryConfigService;
import com.library.ai.chat.AiService;

/**
 * AI 渠道配置：来自启用的 AI 渠道（多渠道按 sort 排序，见 {@link LibraryConfigService}）。
 * channelId/name 用于故障转移的冷却记忆与提示文案；无启用渠道时各字段返回空串，由调用方给出「未配置」提示。
 * <p>
 * 从 AiService 内部 record 提升为顶层类型（AiModelFactory 与 AiService 共用）。
 */
public record AiConfig(Long channelId, String name, String provider, String apiKey, String model,
                       String endpoint, boolean thinkingEnabled) {

    /** 全空配置（无启用渠道时的占位返回） */
    public static AiConfig empty() {
        return new AiConfig(null, "", "", "", "", "", false);
    }
}
