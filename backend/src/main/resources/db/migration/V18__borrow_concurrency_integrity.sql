-- ===== V18：借阅/库存并发一致性约束 =====
-- 背景：并发归还确认会出现 available_count > total_count、同一借阅重复生成罚款；
--      并发借阅会出现重复活跃记录与借阅码唯一键冲突。
-- 原则：应用层改为条件更新（CAS），数据库侧用唯一键 / CHECK 兜底，二者缺一不可。

-- 1) 修复历史异常库存：可借数必须落在 [0, total_count]
UPDATE books SET available_count = total_count WHERE available_count > total_count;
UPDATE books SET available_count = 0 WHERE available_count < 0;

-- 2) 库存边界约束（MySQL 8.0.16+ 强制执行，防止应用层再写出越界库存）
ALTER TABLE books
  ADD CONSTRAINT chk_books_available
  CHECK (available_count >= 0 AND available_count <= total_count);

-- 3) 活跃借阅唯一：同一用户同一本书同时只能有一条未完结记录。
--    MySQL 没有部分索引，用生成列把「活跃状态」映射为 1、已完结映射为 NULL；
--    唯一索引允许多个 NULL，因此历史已归还/已取消记录不受影响。
ALTER TABLE borrows
  ADD COLUMN active_flag TINYINT
    GENERATED ALWAYS AS (CASE WHEN status IN (0, 1, 3, 5) THEN 1 ELSE NULL END) STORED
    COMMENT '活跃借阅标记：未完结=1，已归还/已取消=NULL（配合唯一键防并发重复借阅）',
  ADD UNIQUE KEY uk_active_borrow (user_id, book_id, active_flag);

-- 4) 罚款按「借阅记录 + 罚款类型」唯一，防止并发归还重复生成同类型罚款
ALTER TABLE fines
  ADD COLUMN fine_type VARCHAR(20) NOT NULL DEFAULT 'OVERDUE_RETURN'
    COMMENT '罚款类型：OVERDUE_RETURN 逾期归还',
  ADD UNIQUE KEY uk_fine_borrow_type (borrow_record_id, fine_type);

-- 5) 借阅码序列：替代 MAX(borrow_no)+1，按天分配，消除并发撞 uk_borrow_no
CREATE TABLE biz_sequence (
  biz_key   VARCHAR(64) NOT NULL COMMENT '业务键，如 borrow:20261204',
  next_val  BIGINT      NOT NULL DEFAULT 0 COMMENT '已分配的最大序号',
  PRIMARY KEY (biz_key)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='业务序列号（借阅码等）';

-- 6) 用存量借阅码初始化各天序列，避免迁移后从 1 开始撞历史单号。
--    借阅码格式：BR + yyyyMMdd + 4 位序号，序号位于第 11 位起。
INSERT INTO biz_sequence (biz_key, next_val)
SELECT CONCAT('borrow:', SUBSTRING(borrow_no, 3, 8)),
       MAX(CAST(SUBSTRING(borrow_no, 11) AS UNSIGNED))
FROM borrows
WHERE borrow_no REGEXP '^BR[0-9]{12}$'
GROUP BY SUBSTRING(borrow_no, 3, 8);
