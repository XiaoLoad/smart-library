package com.library.ai.chat;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 会话当前轮取消句柄的登记与注销：注销只移除自己这一轮，不误删后来者。
 * 注册表是进程级的静态表，每个用例结束后清场。
 */
class AiTurnRegistryTest {

    private final Long convId = 990001L;

    @AfterEach
    void tearDown() {
        AiTurnRegistry.unregister(convId, AiTurnRegistry.get(convId));
    }

    @Test
    @DisplayName("登记后可按会话取到；同一会话新一轮覆盖旧轮")
    void registerAndGet() {
        AiTurnControl first = new AiTurnControl(convId);
        AiTurnControl second = new AiTurnControl(convId);

        AiTurnRegistry.register(convId, first);
        assertThat(AiTurnRegistry.get(convId)).isSameAs(first);
        AiTurnRegistry.register(convId, second);
        assertThat(AiTurnRegistry.get(convId)).isSameAs(second);
    }

    @Test
    @DisplayName("旧轮收尾时注销，不会把后来者从表里删掉")
    void unregisterRemovesOnlyItsOwnTurn() {
        AiTurnControl first = new AiTurnControl(convId);
        AiTurnControl second = new AiTurnControl(convId);
        AiTurnRegistry.register(convId, first);
        AiTurnRegistry.register(convId, second);

        AiTurnRegistry.unregister(convId, first);
        assertThat(AiTurnRegistry.get(convId)).isSameAs(second);

        AiTurnRegistry.unregister(convId, second);
        assertThat(AiTurnRegistry.get(convId)).isNull();
    }

    @Test
    @DisplayName("没有进行中的轮次：返回 null；空参数不登记也不报错")
    void missingTurnIsNull() {
        assertThat(AiTurnRegistry.get(convId)).isNull();
        AiTurnRegistry.register(null, new AiTurnControl(convId));
        AiTurnRegistry.register(convId, null);
        assertThat(AiTurnRegistry.get(convId)).isNull();
    }
}
