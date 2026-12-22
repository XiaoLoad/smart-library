-- ===== V25：AI 书单对话草稿 =====
-- 生成/调整后的书单预览以草稿形式落库，对话内通过 draftId 复用同一份草稿：
-- 调整时更新 payload 并递增 revision；保存时转为正式书单并记录 saved_list_id（幂等）。
-- 未保存/已作废草稿由定时任务按保留天数清理，不长期占用空间。

CREATE TABLE IF NOT EXISTS booklist_drafts (
  id            BIGINT       NOT NULL AUTO_INCREMENT,
  user_id       BIGINT       NOT NULL COMMENT '所有者（读者用户 ID）',
  status        TINYINT      NOT NULL DEFAULT 0 COMMENT '0草稿 1已保存 2已作废',
  revision      INT          NOT NULL DEFAULT 1 COMMENT '草稿版本号，每次对话调整递增',
  payload       MEDIUMTEXT   NOT NULL COMMENT '预览快照 JSON（标题/简介/导读/阶段/书目/元信息）',
  saved_list_id BIGINT       DEFAULT NULL COMMENT '保存生成的正式书单 ID',
  create_time   DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  update_time   DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  KEY idx_draft_user_update (user_id, update_time),
  KEY idx_draft_status_update (status, update_time),
  CONSTRAINT fk_booklist_drafts_user FOREIGN KEY (user_id) REFERENCES users(id),
  CONSTRAINT fk_booklist_drafts_list FOREIGN KEY (saved_list_id) REFERENCES booklists(id) ON DELETE SET NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='AI 书单对话草稿';
