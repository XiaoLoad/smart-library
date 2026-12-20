-- V22：ai_messages 新增 rag_sources（本轮引用的知识库来源）
-- 说明：知识库检索从「每轮无条件注入」改为工具调用（searchLibraryRules）后，引用来源在对话
--       过程中才产生、一次对话可能检索多次，不再能在流开始时一次确定，所以随助手消息一起落库。
--       内容为 JSON 数组：[{"sourceNo":1,"docTitle":"借阅规则","snippet":"…"}]，
--       sourceNo 与回答正文里的「[资料 N]」一一对应；前端加载历史消息时据此重建可点击的引用角标。
--       没有引用知识库的消息为 NULL，旧数据兼容。纯追加列，可随时 DROP 回退。

ALTER TABLE ai_messages
    ADD COLUMN rag_sources TEXT NULL COMMENT '本轮引用的知识库来源（JSON 数组：sourceNo/docTitle/snippet；没有引用时为空）'
    AFTER tool_snapshots;
