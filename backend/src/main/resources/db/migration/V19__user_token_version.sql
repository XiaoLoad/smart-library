-- ===== V19：改密后使旧 JWT 立即失效 =====
-- JwtInterceptor 每次请求回查用户，比对 token 中的 tv（token version）与库中值；
-- 改密时 token_version + 1，旧 token 立即失效，无需维护服务端会话或黑名单。
ALTER TABLE users
  ADD COLUMN token_version BIGINT NOT NULL DEFAULT 0
  COMMENT 'token 版本：改密时自增，旧 token 立即失效';
