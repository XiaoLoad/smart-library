-- V21：AI Agent 轨迹的状态新增「用户停止」
-- 说明：停止生成改为服务端真取消后，被用户中途停下的那一轮单独记为 cancelled，
--       与异常（error）、循环超限降级（degraded）区分开，轨迹页可单独筛选。
--       只改列注释：类型、长度、默认值与 V10 完全一致，没有数据变更。

ALTER TABLE ai_agent_traces
    MODIFY COLUMN status VARCHAR(16) NOT NULL DEFAULT 'success'
        COMMENT 'success=正常完成, degraded=降级, error=异常, cancelled=用户停止';
