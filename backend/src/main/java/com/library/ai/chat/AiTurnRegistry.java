package com.library.ai.chat;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 会话当前轮的取消句柄注册表。
 * <p>
 * chat() 开始时把本轮的 {@link AiTurnControl} 登记到这里，停止生成接口按会话 ID 取它来取消。
 * 写法对齐 {@link AiSseSessionRegistry}：单实例内存实现，每会话保留最新的一轮。
 * <p>
 * 本轮收尾（正常完成或取消）时必须注销：留在表里的句柄会让「停止」按钮看起来生效，
 * 实际取消的是一轮早已结束的对话。 */
public final class AiTurnRegistry {

    private static final Map<Long, AiTurnControl> TURNS = new ConcurrentHashMap<>();

    private AiTurnRegistry() {
    }

    /** 登理会话当前轮的取消句柄（新一轮覆盖旧轮） */
    public static void register(Long conversationId, AiTurnControl turn) {
        if (conversationId != null && turn != null) {
            TURNS.put(conversationId, turn);
        }
    }

    /** 取会话当前轮的取消句柄；没有进行中的轮次时返回 null */
    public static AiTurnControl get(Long conversationId) {
        return conversationId == null ? null : TURNS.get(conversationId);
    }

    /** 本轮结束时注销；只移除自己这一轮，不误删后来者 */
    public static void unregister(Long conversationId, AiTurnControl turn) {
        if (conversationId != null && turn != null) {
            TURNS.remove(conversationId, turn);
        }
    }
}
