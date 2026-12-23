-- ===== V26 演示数据支撑 =====
-- 为演示场景引入两类能力：
--   1. 超级管理身份（user_type=4）：既不是管理员也不是读者，仅它能调用 /ops/demo 演示数据接口。
--      后门账号不再写死在迁移里（避免明文凭据入库），由启动时 SuperAdminInitializer
--      依据环境变量 SUPER_ADMIN_PASSWORD 创建/启用/校准密码；不配变量则账号保持禁用/不存在。
--   2. borrows.is_demo 标记列：演示造的借阅记录打标，
--      清理接口据此恢复库存/删除罚款后物理删除，业务数据不受影响。

ALTER TABLE users
  MODIFY COLUMN user_type TINYINT NOT NULL COMMENT '1教师 2学生 3管理员 4超级管理（演示后门）';

-- 超管不借书，给 user_type=4 占一行额度配置（全部为 0），
-- 避免 selectByType 返回 null 被当成「管理员不可借阅」之外的未知类型分支；
-- 设置页 selectAll 只返回教师/学生，不展示此行
INSERT IGNORE INTO borrow_limits (user_type, max_books, loan_days, renew_max_count, renew_days, pickup_days) VALUES
  (4, 0, 0, 0, 0, 0);

ALTER TABLE borrows
  ADD COLUMN is_demo TINYINT NOT NULL DEFAULT 0 COMMENT '演示数据标记：1=演示造的记录，可被清理接口恢复后删除',
  ADD KEY idx_is_demo (is_demo);
