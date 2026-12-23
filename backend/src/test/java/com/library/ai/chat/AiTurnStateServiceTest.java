package com.library.ai.chat;

import com.library.ai.chat.entity.AiMessage;
import com.library.ai.chat.entity.AiTurnState;
import com.library.ai.chat.mapper.AiMessageMapper;
import com.library.ai.chat.mapper.AiTurnStateMapper;
import com.library.common.exception.BusinessException;
import dev.langchain4j.agent.tool.ToolExecutionRequest;
import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.ChatMessageDeserializer;
import dev.langchain4j.data.message.ToolExecutionResultMessage;
import dev.langchain4j.data.message.UserMessage;
import dev.langchain4j.memory.ChatMemory;
import dev.langchain4j.memory.chat.MessageWindowChatMemory;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 授权续跑的轮次状态单测：本轮消息的序列化往返与切分、续跑记忆的组装、
 * 重复恢复与续跑上限的判定、引导语的生成。
 */
class AiTurnStateServiceTest {

    private static final String TURN_ID = "turn-1";
    private static final String RECEIPT_OK = AiTurnStateService.RECEIPT_PREFIX
            + " 写操作已完成执行。工具：applyBorrow；结果：成功。详情：借阅成功：BR1";
    private static final String RECEIPT_CANCELLED = AiTurnStateService.RECEIPT_PREFIX
            + "用户已取消，未执行。工具：renewMyBorrow；标题：续借 BR9。这一项操作没有执行";

    private AiTurnStateService service;
    private AiTurnStateMapper stateMapper;
    private AiMessageMapper messageMapper;

    @BeforeEach
    void setUp() {
        service = new AiTurnStateService();
        stateMapper = mock(AiTurnStateMapper.class);
        messageMapper = mock(AiMessageMapper.class);
        ReflectionTestUtils.setField(service, "stateMapper", stateMapper);
        ReflectionTestUtils.setField(service, "messageMapper", messageMapper);
        // 记忆构建只用纯函数部分，不碰会话服务的任何依赖
        ReflectionTestUtils.setField(service, "aiSessionService", new AiSessionService());
    }

    private static AiMessage msg(long id, String role, String content) {
        AiMessage m = new AiMessage();
        m.setId(id);
        m.setRole(role);
        m.setContent(content);
        m.setActive(1);
        return m;
    }

    private static ToolExecutionRequest borrowCall() {
        return ToolExecutionRequest.builder()
                .id("call_1").name("applyBorrow").arguments("{\"bookTitle\":\"围城\"}").build();
    }

    /** 被挂起那一轮的消息：用户提问 → 工具调用 → 工具结果 → 最终回答 */
    private static List<ChatMessage> suspendedTurn() {
        ToolExecutionRequest call = borrowCall();
        return List.of(
                UserMessage.from("帮我借《围城》"),
                dev.langchain4j.data.message.AiMessage.from("我来办理", List.of(call)),
                ToolExecutionResultMessage.from(call, "{\"success\":false,\"awaitingConfirm\":true}"),
                dev.langchain4j.data.message.AiMessage.from("已发起，请在授权卡上确认"));
    }

    private static AiTurnState suspendedState(int chainDepth) {
        AiTurnState state = new AiTurnState();
        state.setTurnId(TURN_ID);
        state.setConversationId(10L);
        state.setUserId(1L);
        state.setBaseMessageId(100L);
        state.setLastMessageId(101L);
        state.setChainDepth(chainDepth);
        state.setStatus(AiTurnStateService.STATUS_SUSPENDED);
        state.setMessagesJson(AiTurnStateService.toMessagesJson(suspendedTurn()));
        return state;
    }

    /** 会话的激活消息：轮前两轮对话、被挂起的那一轮、之后的执行回执与取消回执 */
    private static List<AiMessage> conversationHistory() {
        return List.of(
                msg(90L, "user", "之前的问题"),
                msg(91L, "assistant", "之前的回答"),
                msg(100L, "user", "帮我借《围城》"),
                msg(101L, "assistant", "已发起，请在授权卡上确认"),
                msg(102L, "assistant", RECEIPT_OK),
                msg(103L, "assistant", RECEIPT_CANCELLED));
    }

    @Test
    @DisplayName("消息序列化往返：用户消息、带工具调用的助手消息、工具结果都原样恢复")
    void messagesJsonRoundTrip() {
        List<ChatMessage> restored =
                ChatMessageDeserializer.messagesFromJson(AiTurnStateService.toMessagesJson(suspendedTurn()));

        assertThat(restored).hasSize(4);
        assertThat(((UserMessage) restored.get(0)).singleText()).isEqualTo("帮我借《围城》");
        assertThat(((dev.langchain4j.data.message.AiMessage) restored.get(1)).toolExecutionRequests())
                .extracting(ToolExecutionRequest::name).containsExactly("applyBorrow");
        assertThat(((ToolExecutionResultMessage) restored.get(2)).text()).contains("awaitingConfirm");
        assertThat(restored.get(3)).isEqualTo(suspendedTurn().get(3));
    }

    @Test
    @DisplayName("切出本轮消息：从最后一条用户消息开始到末尾")
    void sliceFromLastUserMessage() {
        ChatMemory memory = MessageWindowChatMemory.withMaxMessages(20);
        memory.add(UserMessage.from("上一问"));
        memory.add(dev.langchain4j.data.message.AiMessage.from("上一答"));
        suspendedTurn().forEach(memory::add);

        List<ChatMessage> turn = AiTurnStateService.sliceTurnMessages(memory.messages(), "帮我借《围城》");

        assertThat(turn).hasSize(4);
        assertThat(((UserMessage) turn.get(0)).singleText()).isEqualTo("帮我借《围城》");
    }

    @Test
    @DisplayName("切出本轮消息：末尾追加纠偏重试指令时仍从原用户消息开始")
    void sliceFromOriginalUserMessageWhenRetryPromptAppended() {
        ChatMemory memory = MessageWindowChatMemory.withMaxMessages(20);
        memory.add(UserMessage.from("上一问"));
        memory.add(dev.langchain4j.data.message.AiMessage.from("上一答"));
        suspendedTurn().forEach(memory::add);
        memory.add(UserMessage.from("【系统校验·纠偏重试】请调用写工具"));
        memory.add(dev.langchain4j.data.message.AiMessage.from("已发起，请在授权卡确认"));

        List<ChatMessage> turn = AiTurnStateService.sliceTurnMessages(memory.messages(), "帮我借《围城》");

        assertThat(turn).hasSize(6);
        assertThat(((UserMessage) turn.get(0)).singleText()).isEqualTo("帮我借《围城》");
        assertThat(((UserMessage) turn.get(4)).singleText()).contains("纠偏重试");
    }

    @Test
    @DisplayName("用户消息被窗口淘汰（单轮消息超过窗口）：退回保存整个窗口")
    void sliceFallsBackWhenUserMessageEvicted() {
        ChatMemory memory = MessageWindowChatMemory.withMaxMessages(3);
        suspendedTurn().forEach(memory::add);

        List<ChatMessage> turn = AiTurnStateService.sliceTurnMessages(memory.messages(), "帮我借《围城》");

        assertThat(turn).hasSize(3).isEqualTo(memory.messages());
    }

    @Test
    @DisplayName("续跑：校验通过后取走轮次，记忆 = 轮前文本历史 + 本轮消息 + 之后的系统回执")
    void consumeBuildsResumedMemory() {
        when(stateMapper.selectByTurnId(TURN_ID)).thenReturn(suspendedState(0));
        when(messageMapper.selectById(100L)).thenReturn(msg(100L, "user", "帮我借《围城》"));
        when(stateMapper.markResumed(TURN_ID)).thenReturn(1);
        when(messageMapper.selectByConversationId(10L)).thenReturn(conversationHistory());

        AiTurnStateService.ResumePlan plan = service.consume(TURN_ID, 10L, 1L);

        verify(stateMapper).markResumed(TURN_ID);
        assertThat(plan.chainDepth()).isZero();
        assertThat(plan.nextDepth()).isEqualTo(1);
        assertThat(plan.originalQuery()).isNull();
        assertThat(plan.guide()).contains("共 2 项，成功 1 项，取消 1 项");

        List<ChatMessage> memory = plan.memory().get().messages();
        assertThat(memory).hasSize(8);
        assertThat(((UserMessage) memory.get(0)).singleText()).isEqualTo("之前的问题");
        assertThat(((UserMessage) memory.get(2)).singleText()).isEqualTo("帮我借《围城》");
        assertThat(((dev.langchain4j.data.message.AiMessage) memory.get(3)).toolExecutionRequests()).hasSize(1);
        assertThat(memory.get(4)).isInstanceOf(ToolExecutionResultMessage.class);
        assertThat(((dev.langchain4j.data.message.AiMessage) memory.get(5)).text()).isEqualTo("已发起，请在授权卡上确认");
        assertThat(((dev.langchain4j.data.message.AiMessage) memory.get(6)).text()).isEqualTo(RECEIPT_OK);
        assertThat(((dev.langchain4j.data.message.AiMessage) memory.get(7)).text()).isEqualTo(RECEIPT_CANCELLED);
        // 每次重建都是一份新记忆：渠道切换重跑时不会被上一次失败的尝试污染
        assertThat(plan.memory().get()).isNotSameAs(plan.memory().get());
    }

    @Test
    @DisplayName("续跑次数已达上限：返回 429，轮次不被取走")
    void chainDepthExceededRejectsWithoutConsuming() {
        when(stateMapper.selectByTurnId(TURN_ID)).thenReturn(suspendedState(3));

        assertThatThrownBy(() -> service.consume(TURN_ID, 10L, 1L))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("续跑次数已达上限");

        verify(stateMapper, never()).markResumed(anyString());
    }

    @Test
    @DisplayName("已被恢复过（条件更新影响 0 行）：返回 409")
    void alreadyResumedIsRejected() {
        when(stateMapper.selectByTurnId(TURN_ID)).thenReturn(suspendedState(0));
        when(messageMapper.selectById(100L)).thenReturn(msg(100L, "user", "帮我借《围城》"));
        when(stateMapper.markResumed(TURN_ID)).thenReturn(0);

        assertThatThrownBy(() -> service.consume(TURN_ID, 10L, 1L))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("已经在续跑");
        verify(messageMapper, never()).selectByConversationId(anyLong());
    }

    @Test
    @DisplayName("被挂起的那一轮切到了其他分支：返回 409，轮次不被取走")
    void switchedAwayBranchIsRejected() {
        when(stateMapper.selectByTurnId(TURN_ID)).thenReturn(suspendedState(0));
        AiMessage inactive = msg(100L, "user", "帮我借《围城》");
        inactive.setActive(0);
        when(messageMapper.selectById(100L)).thenReturn(inactive);

        assertThatThrownBy(() -> service.consume(TURN_ID, 10L, 1L))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("其他分支");

        verify(stateMapper, never()).markResumed(anyString());
    }

    @Test
    @DisplayName("轮次不存在，或不属于该会话用户：返回 404")
    void missingOrForeignTurnIsRejected() {
        when(stateMapper.selectByTurnId("nope")).thenReturn(null);
        when(stateMapper.selectByTurnId(TURN_ID)).thenReturn(suspendedState(0));

        assertThatThrownBy(() -> service.consume("nope", 10L, 1L))
                .isInstanceOf(BusinessException.class).hasMessageContaining("没有找到");
        assertThatThrownBy(() -> service.consume(TURN_ID, 10L, 2L))
                .isInstanceOf(BusinessException.class).hasMessageContaining("没有找到");
        assertThatThrownBy(() -> service.consume(" ", 10L, 1L))
                .isInstanceOf(BusinessException.class).hasMessageContaining("没有找到");
    }

    @Test
    @DisplayName("引导语按回执里的结果数量生成；全部取消走拒绝口径，防止模型重新发卡")
    void guideFollowsReceipts() {
        assertThat(AiTurnStateService.buildGuide(List.of(
                msg(1L, "assistant", RECEIPT_OK),
                msg(2L, "assistant", RECEIPT_OK),
                msg(3L, "assistant", RECEIPT_CANCELLED),
                msg(4L, "assistant", AiTurnStateService.RECEIPT_PREFIX + " 写操作已完成执行。工具：x；结果：失败。"),
                msg(5L, "user", "不是回执"))))
                .contains("共 4 项，成功 2 项，取消 1 项，失败 1 项")
                .contains("逐项列出单号汇总")
                .contains("尚未发起的写操作")
                .contains("不要要求用户再说「继续」");

        assertThat(AiTurnStateService.buildGuide(List.of(msg(1L, "assistant", RECEIPT_CANCELLED))))
                .contains("已被用户全部取消")
                .contains("本轮不要再为这些操作重发授权")
                .contains("后续消息中再次明确要求办理");

        assertThat(AiTurnStateService.buildGuide(List.of()))
                .contains("没有得到任何执行结果").contains("重新发起授权");
    }

    @Test
    @DisplayName("挂起失败不影响对话：只返回 false；过期清理按保留时长删除")
    void suspendFailureIsSwallowedAndPurgeUsesRetention() {
        doThrow(new RuntimeException("db down")).when(stateMapper).insert(any(AiTurnState.class));

        assertThat(service.suspend(suspendedState(0))).isFalse();

        service.scheduledPurge();
        verify(stateMapper).deleteExpired(anyInt());
    }
}
