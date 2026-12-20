package com.library.ai.chat;

import dev.langchain4j.model.chat.response.StreamingHandle;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 一轮对话的取消句柄单测：收尾只执行一次、取消只生效一次、
 * 上游流能中断就中断、不支持中断的渠道不报错。
 */
class AiTurnControlTest {

    /** 可观察的流句柄替身：记录 cancel 被调用的次数，可配置为「不支持取消」 */
    private static final class Handle implements StreamingHandle {
        private final AtomicInteger cancels = new AtomicInteger();
        private final boolean supported;

        Handle(boolean supported) {
            this.supported = supported;
        }

        @Override
        public void cancel() {
            if (!supported) {
                throw new UnsupportedOperationException("streaming cancellation is not supported");
            }
            cancels.incrementAndGet();
        }

        @Override
        public boolean isCancelled() {
            return cancels.get() > 0;
        }
    }

    @Test
    @DisplayName("取消：置位、中断上游流、同步执行收尾；再取消一次不再收尾")
    void cancelRunsFinalizerOnceAndInterruptsUpstream() {
        AiTurnControl turn = new AiTurnControl(10L);
        AtomicInteger finalized = new AtomicInteger();
        turn.setOnCancel(finalized::incrementAndGet);
        Handle handle = new Handle(true);
        turn.setUpstream(handle);

        assertThat(turn.cancel()).isTrue();
        assertThat(turn.isCancelled()).isTrue();
        assertThat(handle.isCancelled()).isTrue();
        assertThat(finalized.get()).isEqualTo(1);

        assertThat(turn.cancel()).isFalse();
        assertThat(finalized.get()).isEqualTo(1);
    }

    @Test
    @DisplayName("取消先于收尾登记到达：只置标志不报错，由对话流程在发起模型调用前自行检查")
    void cancelBeforeFinalizerRegisteredOnlySetsFlag() {
        AiTurnControl turn = new AiTurnControl(10L);

        assertThat(turn.cancel()).isTrue();
        assertThat(turn.isCancelled()).isTrue();
    }

    @Test
    @DisplayName("收尾权只归一方：正常完成与取消同时到达时，只有先到的那个收尾")
    void onlyOneSideFinalizes() {
        AiTurnControl turn = new AiTurnControl(10L);
        AtomicInteger finalized = new AtomicInteger();
        turn.setOnCancel(() -> {
            if (turn.tryFinish()) {
                finalized.incrementAndGet();
            }
        });

        // 正常完成先抢到收尾权；随后到达的取消执行收尾动作，却抢不到收尾权
        assertThat(turn.tryFinish()).isTrue();
        assertThat(turn.cancel()).isTrue();
        assertThat(finalized.get()).isZero();
        assertThat(turn.tryFinish()).isFalse();
    }

    @Test
    @DisplayName("渠道不支持中断：忽略异常，取消照常生效")
    void unsupportedUpstreamDoesNotBreakCancel() {
        AiTurnControl turn = new AiTurnControl(10L);
        AtomicInteger finalized = new AtomicInteger();
        turn.setOnCancel(finalized::incrementAndGet);
        turn.setUpstream(new Handle(false));

        assertThat(turn.cancel()).isTrue();
        assertThat(finalized.get()).isEqualTo(1);
    }

    @Test
    @DisplayName("还没有拿到流句柄就取消：不报错；之后到达的句柄可由静态方法就地中断")
    void noUpstreamYetIsFine() {
        AiTurnControl turn = new AiTurnControl(10L);

        assertThat(turn.cancel()).isTrue();

        Handle late = new Handle(true);
        AiTurnControl.interruptUpstream(null);
        AiTurnControl.interruptUpstream(late);
        assertThat(late.isCancelled()).isTrue();
    }
}
