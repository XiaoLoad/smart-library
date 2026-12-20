-- ===== V20：读者私有书单 =====
-- 书单、阅读线阶段、书目条目三张表。
-- 阅读进度不落库：由借阅记录实时推导，避免书单状态与借阅状态不一致。
-- 当前仅支持私有书单，后续如需公开/分享/导入，可在本表基础上扩展可见性与分享码。

CREATE TABLE IF NOT EXISTS booklists (
  id              BIGINT       NOT NULL AUTO_INCREMENT,
  user_id         BIGINT       NOT NULL COMMENT '所有者（读者用户 ID）',
  title           VARCHAR(60)  NOT NULL COMMENT '书单标题',
  description     VARCHAR(200) NOT NULL DEFAULT '' COMMENT '书单简介',
  source          TINYINT      NOT NULL DEFAULT 0 COMMENT '0手动创建 1AI生成',
  guide           TEXT         DEFAULT NULL COMMENT '阅读导读（Markdown 纯文本）',
  generation_meta VARCHAR(1000) DEFAULT NULL COMMENT 'AI 生成元信息 JSON（策略/借阅数/过滤数等）',
  create_time     DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  update_time     DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  KEY idx_booklist_user_update (user_id, update_time),
  CONSTRAINT fk_booklists_user FOREIGN KEY (user_id) REFERENCES users(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='读者书单';

CREATE TABLE IF NOT EXISTS booklist_stages (
  id          BIGINT       NOT NULL AUTO_INCREMENT,
  booklist_id BIGINT       NOT NULL COMMENT '所属书单',
  name        VARCHAR(40)  NOT NULL DEFAULT '' COMMENT '阶段名称，空表示未命名阶段',
  goal        VARCHAR(200) NOT NULL DEFAULT '' COMMENT '阶段阅读目标',
  sort_order  INT          NOT NULL DEFAULT 1 COMMENT '阶段顺序',
  create_time DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  KEY idx_stage_list_order (booklist_id, sort_order),
  CONSTRAINT fk_booklist_stages_list FOREIGN KEY (booklist_id) REFERENCES booklists(id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='书单阅读线阶段';

CREATE TABLE IF NOT EXISTS booklist_items (
  id          BIGINT       NOT NULL AUTO_INCREMENT,
  booklist_id BIGINT       NOT NULL COMMENT '所属书单',
  stage_id    BIGINT       NOT NULL COMMENT '所属阶段',
  book_id     BIGINT       NOT NULL COMMENT '图书 ID',
  sort_order  INT          NOT NULL DEFAULT 1 COMMENT '阶段内阅读顺序',
  reason      VARCHAR(200) NOT NULL DEFAULT '' COMMENT '推荐理由/阅读提示',
  create_time DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  UNIQUE KEY uk_booklist_book (booklist_id, book_id),
  KEY idx_item_stage_order (stage_id, sort_order),
  KEY idx_item_book (book_id),
  CONSTRAINT fk_booklist_items_list FOREIGN KEY (booklist_id) REFERENCES booklists(id) ON DELETE CASCADE,
  CONSTRAINT fk_booklist_items_stage FOREIGN KEY (stage_id) REFERENCES booklist_stages(id) ON DELETE CASCADE,
  CONSTRAINT fk_booklist_items_book FOREIGN KEY (book_id) REFERENCES books(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='书单书目条目';
