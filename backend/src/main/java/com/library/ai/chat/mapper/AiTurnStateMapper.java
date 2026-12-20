package com.library.ai.chat.mapper;

import com.library.ai.chat.entity.AiTurnState;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface AiTurnStateMapper {

    void insert(AiTurnState state);

    /** 按轮次标识取状态；没有则返回 null */
    AiTurnState selectByTurnId(@Param("turnId") String turnId);

    /**
     * 条件更新：只有仍处于 suspended 的状态才会被改成 resumed。
     *
     * @return 影响行数；0 表示已被恢复过（重复点击、并发）或已不存在
     */
    int markResumed(@Param("turnId") String turnId);

    /** 删除超过保留时长的轮次状态（挂起与已续跑的一并清理） */
    int deleteExpired(@Param("retentionMinutes") int retentionMinutes);

    /** 会话删除时清掉它的轮次状态 */
    void deleteByConversationId(@Param("conversationId") Long conversationId);
}
