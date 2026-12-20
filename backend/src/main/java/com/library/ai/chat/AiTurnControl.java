package com.library.ai.chat;

import dev.langchain4j.model.chat.response.StreamingHandle;
import lombok.extern.slf4j.Slf4j;

import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 一轮对话的取消句柄：用户点「停止生成」时置位。
 * <p>
 * 以前的「停止生成」只在前端断开 fetch，服务端的模型流照常跑完——工具照常执行，
 * 自动执行档下的写操作与授权卡的签发都不会停，最后还把完整回答落库。
 * 取消接口通过本类把本轮标记为已取消，三处据此停下来：
 * <ul>
 *   <li>工具入口：被取消后尚未执行的工具调用一律不执行（见 BaseLibraryTools）；</li>
 *   <li>授权签发：不再签发令牌，已签发的按轮次作废；</li>
 *   <li>流式回调：取消之后到达的增量、完成、错误一律空转。</li>
 * </ul>
 * 收尾（落库、轨迹、关流）只执行一次：正常完成与取消可能同时到达，由 {@link #tryFinish}
 * 决定谁来收尾，另一方空转。上游流能中断就顺带中断（省 token），但正确性不依赖它——
 * 模型渠道不支持取消时，靠上面的入口拦截同样能停下。
 */
@Slf4j
public final class AiTurnControl {

    private final Long conversationId;
    private final AtomicBoolean cancelled = new AtomicBoolean(false);
    private final AtomicBoolean finished = new AtomicBoolean(false);

    /**
     * 取消时的收尾动作，流搭好后由 AiService 登记。
     * 登记之前到达的取消只置标志：AiService 在发起模型调用前会再查一次标志。
     */
    private volatile Runnable onCancel;

    /** 最近一次模型请求的流句柄：每轮工具调用之后都是新请求、新句柄，随增量回调更新 */
    private volatile StreamingHandle upstream;

    public AiTurnControl(Long conversationId) {
        this.conversationId = conversationId;
    }

    public Long getConversationId() {
        return conversationId;
    }

    /** 本轮是否已被用户停止 */
    public boolean isCancelled() {
        return cancelled.get();
    }

    /** 登记取消时的收尾动作 */
    public void setOnCancel(Runnable onCancel) {
        this.onCancel = onCancel;
    }

    /** 记下当前模型请求的流句柄，之后到达的取消请求可以直接中断它 */
    public void setUpstream(StreamingHandle handle) {
        this.upstream = handle;
    }

    /**
     * 请求取消本轮：置位、尽量中断上游流，并同步执行收尾（已登记时）。
     *
     * @return true 表示本次调用把本轮从进行中改为已取消；此前已取消过返回 false
     */
    public boolean cancel() {
        if (!cancelled.compareAndSet(false, true)) {
            return false;
        }
        interruptUpstream(upstream);
        Runnable finalizeTurn = onCancel;
        if (finalizeTurn != null) {
            finalizeTurn.run();
        }
        return true;
    }

    /** 抢占收尾权：true 表示由调用方收尾；false 表示另一方已经收尾，调用方直接空转 */
    public boolean tryFinish() {
        return finished.compareAndSet(false, true);
    }

    /**
     * 中断上游模型流。模型渠道不支持取消时，框架给的是占位句柄，cancel 会抛运行时异常，
     * 忽略即可——本轮靠入口拦截停下，这里只是省 token。
     */
    public static void interruptUpstream(StreamingHandle handle) {
        if (handle == null) {
            return;
        }
        try {
            handle.cancel();
        } catch (RuntimeException e) {
            log.debug("[AI] 当前渠道不支持中断模型流，改由入口拦截收尾: {}", e.getMessage());
        }
    }
}
