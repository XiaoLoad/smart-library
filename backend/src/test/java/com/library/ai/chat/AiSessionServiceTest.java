package com.library.ai.chat;

import com.library.ai.chat.entity.AiConversation;
import com.library.ai.chat.mapper.AiConversationMapper;
import com.library.ai.chat.mapper.AiMessageMapper;
import com.library.ai.chat.mapper.AiTurnStateMapper;
import com.library.common.exception.BusinessException;
import com.library.security.CurrentUser;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 会话批量删除单测：归属校验、幂等跳过的 ID、整批拒绝不半删与缓存清理。
 */
class AiSessionServiceTest {

    private static final Long USER_ID = 10L;

    private AiSessionService service;
    private AiConversationMapper conversationMapper;
    private AiMessageMapper messageMapper;
    private AiTurnStateMapper turnStateMapper;
    private Cache cache;

    @BeforeEach
    void setUp() {
        service = new AiSessionService();
        conversationMapper = mock(AiConversationMapper.class);
        messageMapper = mock(AiMessageMapper.class);
        turnStateMapper = mock(AiTurnStateMapper.class);
        CacheManager cacheManager = mock(CacheManager.class);
        cache = mock(Cache.class);
        when(cacheManager.getCache(anyString())).thenReturn(cache);
        ReflectionTestUtils.setField(service, "conversationMapper", conversationMapper);
        ReflectionTestUtils.setField(service, "messageMapper", messageMapper);
        ReflectionTestUtils.setField(service, "turnStateMapper", turnStateMapper);
        ReflectionTestUtils.setField(service, "cacheManager", cacheManager);
        CurrentUser.set(USER_ID, "reader", 2);
    }

    @AfterEach
    void tearDown() {
        CurrentUser.clear();
    }

    private static AiConversation conv(Long id, Long userId) {
        AiConversation c = new AiConversation();
        c.setId(id);
        c.setUserId(userId);
        return c;
    }

    @Test
    @DisplayName("批量删除：删除本人多条会话的消息、轮次状态与缓存，重复与空 ID 忽略")
    void deletesOwnedConversations() {
        when(conversationMapper.selectById(1L)).thenReturn(conv(1L, USER_ID));
        when(conversationMapper.selectById(2L)).thenReturn(conv(2L, USER_ID));

        int deleted = service.deleteConversations(Arrays.asList(1L, 2L, 1L, null));

        assertThat(deleted).isEqualTo(2);
        verify(messageMapper).deleteByConversationId(1L);
        verify(turnStateMapper).deleteByConversationId(1L);
        verify(conversationMapper).deleteById(1L);
        verify(messageMapper).deleteByConversationId(2L);
        verify(turnStateMapper).deleteByConversationId(2L);
        verify(conversationMapper).deleteById(2L);
        verify(cache).evict(1L);
        verify(cache).evict(2L);
    }

    @Test
    @DisplayName("批量删除：不存在的 ID 忽略，重复调用保持幂等")
    void ignoresMissingIds() {
        when(conversationMapper.selectById(99L)).thenReturn(null);

        assertThat(service.deleteConversations(List.of(99L))).isZero();

        verify(conversationMapper, never()).deleteById(anyLong());
        verify(messageMapper, never()).deleteByConversationId(anyLong());
    }

    @Test
    @DisplayName("批量删除：会话有在跑轮次时先取消轮次再删除")
    void cancelsRunningTurnBeforeDelete() {
        when(conversationMapper.selectById(3L)).thenReturn(conv(3L, USER_ID));
        AtomicBoolean cancelled = new AtomicBoolean(false);
        AiTurnControl turn = new AiTurnControl(3L);
        turn.setOnCancel(() -> cancelled.set(true));
        AiTurnRegistry.register(3L, turn);
        try {
            assertThat(service.deleteConversations(List.of(3L))).isEqualTo(1);
            assertThat(cancelled).isTrue();
            verify(conversationMapper).deleteById(3L);
        } finally {
            AiTurnRegistry.unregister(3L, turn);
        }
    }

    @Test
    @DisplayName("批量删除：含他人会话时整批拒绝 403，且不删除任何一条")
    void rejectsWholeBatchWhenAnyForeignConversation() {
        when(conversationMapper.selectById(1L)).thenReturn(conv(1L, USER_ID));
        when(conversationMapper.selectById(2L)).thenReturn(conv(2L, 99L));

        assertThatThrownBy(() -> service.deleteConversations(List.of(1L, 2L)))
                .isInstanceOfSatisfying(BusinessException.class, e -> {
                    assertThat(e.getCode()).isEqualTo(403);
                    assertThat(e.getMessage()).contains("无权删除该会话");
                });

        verify(conversationMapper, never()).deleteById(anyLong());
        verify(messageMapper, never()).deleteByConversationId(anyLong());
        verify(turnStateMapper, never()).deleteByConversationId(anyLong());
        verify(cache, never()).evict(anyLong());
    }
}
