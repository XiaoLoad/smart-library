-- V23：授权续跑的轮次状态表 ai_turn_states
-- 说明：写操作被授权卡挂起的那一轮，把本轮的消息列表（含工具调用与结果）保存下来；
--       用户处理完授权后前端调用 /ai/chat/resume，服务端据此恢复本轮记忆并续跑。
--       以前续跑由前端发一条固定文案的新对话，模型只能从落库的文本回执里重新推断任务进度，
--       工具调用的中间过程全丢。
--   base_message_id = 本轮用户消息的 id，续跑记忆从它开始；
--   last_message_id = 本轮最后一条落库消息的 id，之后的系统回执在续跑时补进记忆；
--   chain_depth     = 这条任务链上已经续跑过的次数，超过上限返回 429；
--   status          = suspended（待续跑）→ resumed（已续跑），条件更新防重复恢复。
--   过期的状态由定时任务清理。可随时 DROP 回退，续跑退回前端的固定文案方式。

CREATE TABLE IF NOT EXISTS ai_turn_states (
  id              BIGINT      NOT NULL AUTO_INCREMENT,
  turn_id         VARCHAR(64) NOT NULL COMMENT '轮次标识（与 ai_agent_traces.turn_id 相同）',
  conversation_id BIGINT      NOT NULL COMMENT '会话 ID',
  user_id         BIGINT      NOT NULL COMMENT '发起用户 ID',
  group_key       VARCHAR(64) DEFAULT NULL COMMENT '本轮的分支分组标识（续跑的回答落回同一组）',
  base_message_id BIGINT      NOT NULL COMMENT '本轮用户消息的 id：续跑记忆从它开始',
  last_message_id BIGINT      NOT NULL COMMENT '本轮最后一条落库消息的 id：之后的系统回执在续跑时补进记忆',
  chain_depth     INT         NOT NULL DEFAULT 0 COMMENT '这条任务链上已经续跑过的次数',
  pending_count   INT         NOT NULL DEFAULT 0 COMMENT '挂起时仍待确认的授权数',
  user_query      VARCHAR(500) DEFAULT NULL COMMENT '本轮用户提问（截断存储）',
  messages_json   MEDIUMTEXT  NOT NULL COMMENT '本轮的消息列表（含工具调用与结果），JSON',
  status          VARCHAR(16) NOT NULL DEFAULT 'suspended' COMMENT 'suspended=待续跑, resumed=已续跑',
  create_time     DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP,
  update_time     DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  UNIQUE KEY uk_ai_turn_states_turn_id (turn_id),
  KEY idx_ai_turn_states_conversation (conversation_id),
  KEY idx_ai_turn_states_status_time (status, create_time)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
