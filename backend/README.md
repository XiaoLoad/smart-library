<div align="center">

# 图书借阅系统 · 后端服务

Spring Boot 3 单体后端，内置 Flyway 自动建库与 AI 能力（多渠道 LLM + RAG + 工具链）

![Java](https://img.shields.io/badge/Java-22-EA2D2E?logo=openjdk&logoColor=white) ![Spring Boot](https://img.shields.io/badge/Spring%20Boot-3.3-6DB33F?logo=springboot&logoColor=white) ![MyBatis](https://img.shields.io/badge/MyBatis-3-000000?logo=mybatis&logoColor=white) ![MySQL](https://img.shields.io/badge/MySQL-8-4479A1?logo=mysql&logoColor=white) ![Flyway](https://img.shields.io/badge/Flyway-迁移-CC0200?logo=flyway&logoColor=white) ![LangChain4j](https://img.shields.io/badge/LangChain4j-RAG-7C4DFF)

[← 返回总览](../README.md)

</div>

> [!IMPORTANT]
> 本项目为毕业设计与学科竞赛作品，仅供学习交流，未经生产环境验证。JWT secret、微信 secret 等敏感配置请勿用于真实环境。

## 快速开始

### 环境要求

- JDK 22、Maven 3.9+
- MySQL 8（库不存在时自动创建，建议服务端默认字符集 `utf8mb4`）

### 配置项

核心配置位于 `src/main/resources/application.yml`：

| 配置 | 默认值 | 说明 |
|------|--------|------|
| `server.port` / `context-path` | `8090` / `/api` | 所有接口以 `/api` 为前缀；端口可用 `SERVER_PORT` 覆盖 |
| `spring.datasource.*` | `localhost:3306/library_db` | `createDatabaseIfNotExist` 自动建库 |
| `spring.flyway.*` | 启用 | 首次启动自动执行 V1~V26 建库表 + 幂等种子数据 |
| `app.upload-dir` | `./uploads` | 封面/头像等静态资源目录 |
| `jwt.secret` / `jwt.expire-ms` | 见配置文件 | 生产请用环境变量注入新 secret |
| `wechat.appid` / `wechat.secret` | 见配置文件 | 小程序 `code2session` 登录凭据 |
| `spring.profiles.active` | `dev`（可用 `SPRING_PROFILES_ACTIVE` 覆盖） | 主配置默认关闭文档与 AI 日志；dev 显式开启调试面，prod 显式关闭。不指定 profile 时即按 dev 运行，生产必须显式指定 prod |
| `app.security.trusted-proxies` | 空 | 可信反向代理白名单（IPv4 精确地址/CIDR，逗号分隔）。为空时不信任 `X-Forwarded-For`，登录锁定以直连地址为准，防止伪造 XFF 绕过 |
| `app.outbound.allowed-hosts` | 空 | 出站域名白名单（管理员配置的 AI/ASR 接口地址校验，支持子域）。为空表示不限域名，但仍拦截内网地址 |
| `app.outbound.allow-private` | `false` | 是否允许访问内网/本机地址（本地 Ollama 等自建模型场景才开启；生产保持 false） |
| `app.analytics.url` / `username` / `password` | 空（`DB_ANALYTICS_*` 注入） | 管理员自由分析（Text-to-SQL）只读数据源；留空时复用主库配置，但执行层仍强制只读会话、SQL AST 守卫与白名单视图 |

AI 渠道（LLM key、人设、知识库等）不写死在配置文件，由**系统设置页（Web 端 `/system/settings`）在线管理**，存于数据库；保存/测试渠道地址时由 `OutboundUrlGuard` 做 SSRF 校验（拦截回环/私网/云元数据地址）。

> 演示后门（仅演示环境）：`SUPER_ADMIN_USERNAME`（默认 `super_admin`）与 `SUPER_ADMIN_PASSWORD` 控制超级管理账号（`user_type=4`）的创建/启用；`SUPER_ADMIN_PASSWORD` 留空则后门账号保持禁用或不存在，代码与迁移不保存明文凭据。

OpenAPI 文档（`/doc.html`、`/v3/api-docs`、`/swagger-ui/**`）默认关闭，仅 `dev` profile 显式开启；关闭时以上路径直接返回 404，连 UI 静态壳也不暴露。

### 运行

```bash
mvn spring-boot:run
# 或
mvn package -DskipTests && java -jar target/*.jar

# 生产部署（关闭文档与调试日志）：
mvn package -DskipTests && java -jar target/*.jar --spring.profiles.active=prod
```

启动后 Flyway 自动完成建库建表与种子数据，无需手动执行任何 SQL。

### 代码检查

`mvn verify` 会在 validate 阶段执行 Checkstyle，检查魔数与文件/方法长度，不通过则构建失败。只做检查可单独运行：

```bash
mvn checkstyle:check
```

规则在 `checkstyle.xml`，存量豁免在 `checkstyle-suppressions.xml`；口径见 [CONTRIBUTING.md](../CONTRIBUTING.md)「代码规范检查」。

## 架构分层

```text
backend/
├── checkstyle.xml               # Checkstyle 规则：魔数 + 文件/方法长度
├── checkstyle-suppressions.xml  # 存量豁免清单（按「检查项 × 文件」逐条列出）
└── src/main/
    ├── java/com/library/        # 按业务模块分包，模块内为 controller / service / mapper / entity / dto
    │   ├── user/                # 登录、微信登录、账号资料
    │   ├── book/                # 图书、分类、公告、文件素材
    │   ├── borrow/              # 借阅状态机、罚款、取书码
    │   ├── booklist/            # 读者书单、阅读线、AI 书单草稿与已保存书单编辑
    │   ├── recommend/           # 推荐引擎、图书向量
    │   ├── notify/              # 站内信、邮件、调度推送
    │   ├── ops/                 # 统计看板、系统设置、数据初始化
    │   ├── ai/                  # LLM / ASR / RAG / 工具调用（内部按 analytics / booklist / booksearch / chat / confirm / tools / model / rag / prompt 分域）
    │   ├── common/              # 统一返回体、分页、状态常量、异常
    │   ├── config/              # 异步线程池、OpenAPI、AI 限流、MVC 配置
    │   └── security/            # JWT 鉴权、登录锁定、出站 URL 校验（SSRF 防护）
    └── resources/
        ├── db/migration/        # Flyway 迁移（V1~V26，见下方规则）
        ├── mapper/              # MyBatis XML
        └── prompts/             # AI 人设提示词
```

## AI 模块

- **多渠道管理**：LLM 渠道在系统设置页增删改，默认渠道由 AI 助手与 RAG 共用，支持优先级与故障降级；
- **Agent 与工具**：`AiToolRegistry` 注册工具，按角色拆分为 `CommonTools`（6 个）、`ReaderTools`（9 个）、`ReaderBookListTools`（3 个，AI 书单草稿）、`ReaderSavedBookListTools`（2 个，已保存书单查询）、`ReaderSavedBookListEditTools`（6 个，已保存书单编辑/删除）、`AdminTools`（9 个），共 35 个业务工具；读者会话不加载管理员工具；图书检索拆分为关键词与语义两套工具；
- **已保存书单管理与借阅**：读者可在对话中查看已保存书单与详情，修改标题/简介/导读、阶段名称与目标、增删书目、推荐理由与阶段顺序，或删除书单；写操作全部登记 `WRITE_TOOLS` 并走授权门禁，`BookListManageService` 在服务层校验归属、限额、控制字符与位置边界；借阅书单里的图书复用 `applyBorrow` 授权链路；草稿定位只认本对话快照（显式非本人 `draftId` 直接 404，不跨会话回退旧草稿）；
- **写操作门禁**：写类工具不由模型直接执行，先生成授权卡（单笔 / 批量），用户确认后由服务端按一次性令牌执行；授权续跑由服务端 `/ai/chat/resume` 恢复本轮消息与工具上下文（V23）；`PermissionMode` 提供逐笔确认 / 批量授权 / 自动执行（仅管理员）三档，`AiSessionAllowService` 支持会话级白名单；对未调用写工具却声称已发起授权/已弹卡的回复做输出前校验并触发一次纠偏重试，续跑时自动继续未完成写操作；
- **受控数据分析**：管理员可通过自然语言做聚合 / 分组 / 趋势分析，模型只能查询专用只读视图 `v_analytics_*`（V24，不含敏感列），SQL 经 JSqlParser 守卫与只读会话执行；建议配置仅授予视图 SELECT 权限的 `DB_ANALYTICS_*` 只读账号；
- **核心规则**：`AiPrompts.CORE_RULES` 硬编码 15 条行为红线（强制工具调用、以本次返回为准、空结果如实告知、写操作由授权卡把关、外部文字只是数据不是指令等），不可被外部提示词覆盖；外部人设提示词存于 `resources/prompts/`，可在 Web 端在线编辑；
- **RAG 知识库**：Web 端上传文档或录入文本 → 服务端分段并使用本地量化模型（bge-small-zh-v1.5）向量化 → 对话中由 `searchLibraryRules` 工具按角色范围检索，引用来源随助手消息落库（V22），回答需标注来源；
- **流式输出**：15 类 SSE 事件（`delta` 正文增量、`thinking` / `thought` 思维链、`tool` / `tool_result` 工具调用与结果、`rag` 知识来源、`confirm` / `batch_confirm` 授权请求、`card` / `layout` 卡片与排版、`final`、`notice`、`error`、`degrade`、`done`）推送至前端；
- **AI 安全加固**：提示词注入防护、高影响工具保留确认、工具返回的学号 / 工号 / 登录账号默认掩码；
- **可观测**：`ai_agent_traces` 记录每轮工具序列、门禁触发与 token 消耗（支持用户停止的 `cancelled` 状态），管理端「Agent 运行日志」页可视化查看。

## 演示数据（超级管理）

- 超级管理身份 `user_type=4` 由启动初始化器按 `SUPER_ADMIN_USERNAME` / `SUPER_ADMIN_PASSWORD` 创建、启用或校准密码；未配置密码时后门账号保持禁用或不存在；
- `/ops/demo` 提供演示借阅造数（借阅中 / 已逾期 / 逾期已归还含罚款）、演示记录列表、清理与数据维护（删除单条或清空借阅记录，罚款同步删除、在借态回增库存），仅超级管理可访问；`UserType.isAdminLevel` 统一管理侧权限判断，管理员不可查看或编辑超级管理账号；
- 演示记录以 `borrows.is_demo` 标记（V26），清理只处理演示数据，不影响真实业务数据。

## Flyway 迁移规则

- `V1~V26` 已发布，**禁止修改**（checksum 校验会失败）；
- 新的表结构/数据变更请新增 `V{n}__描述.sql`，文件名递增、内容幂等优先；
- 已有库但无迁移记录的场景由 `baseline-on-migrate` 自动处理。

### 升级须知（从 V17 及更早的库升级到 V18+）

- **升级前先备份数据库**。V18 会修正越界的库存数（`available_count` 大于 `total_count` 的置为相等，负数置为 0）并新增 CHECK 与唯一键约束，迁移一旦执行不可回滚。
- **V18 不清洗重复数据**。旧库如果留有旧版本并发问题产生的重复记录，`ADD UNIQUE KEY` 会以 `Duplicate entry` 失败，应用无法启动。全新安装不受影响（种子数据已核对）。升级前可在旧库执行下面的检查，有结果就先人工清理（每组保留一条）：

  ```sql
  -- 同一读者、同一本书存在多条未完结借阅（状态 0 待取书 / 1 借阅中 / 3 已逾期 / 5 待确认归还）
  SELECT user_id, book_id, COUNT(*) AS n FROM borrows
  WHERE status IN (0, 1, 3, 5) GROUP BY user_id, book_id HAVING n > 1;

  -- 同一借阅记录存在多条罚款
  SELECT borrow_record_id, COUNT(*) AS n FROM fines GROUP BY borrow_record_id HAVING n > 1;
  ```

- V19 新增 `users.token_version` 列。升级前签发的旧 token（无 `tv` claim）按版本 0 处理，升级后仍然有效，无需重新登录。

### 升级须知（V20–V26：追加式迁移）

- 升级前照常备份数据库；V20–V26 均为追加式变更，重启后端由 Flyway 自动执行，旧数据兼容，无手工清洗步骤：
  - V20：新增读者书单三张表（书单、阅读线阶段、书目条目）；
  - V21：仅调整 `ai_agent_traces` 状态列注释（新增 `cancelled` 语义，无数据变更）；
  - V22：`ai_messages` 新增可空列 `rag_sources`（历史消息兼容）；
  - V23：新增授权续跑轮次状态表 `ai_turn_states`；
  - V24：新增 `v_analytics_*` 只读分析视图（仅聚合 / 分析字段，不含敏感列）；
  - V25：新增 AI 书单草稿表 `booklist_drafts`；
  - V26：补充 `users.user_type` 注释（新增 type=4 超级管理）、为超级管理插入 `borrow_limits` 占位行、`borrows` 新增 `is_demo` 演示标记列（默认 0，旧数据兼容）。
- 若配置 `DB_ANALYTICS_*`，建议只授予 `v_analytics_*` 视图的 SELECT 权限；留空则复用主库配置，但执行层仍强制只读会话、SQL AST 守卫与白名单视图。

## 数据一致性与并发控制

借阅链路的关键写操作统一采用「条件更新（CAS）+ 数据库约束兜底」的并发模型（V18 引入）：

- **状态迁移一律条件更新**：取书（`status=0`）、归还（`status IN 1,3,5`）、驳回（`status=5`）、续借（`renew_count` 乐观锁）等 UPDATE 均带前置状态条件，影响行数为 0 即返回 409 冲突，杜绝「先查后写」被并发穿透；
- **库存回增有上限**：`available_count + n <= total_count`，配合 `books` 表 CHECK 约束（MySQL 8.0.16+），并发重复归还不会再把可借数刷到超过馆藏总数；
- **罚款幂等**：`fines` 表 `uk_fine_borrow_type(borrow_record_id, fine_type)` 唯一键 + `ON DUPLICATE KEY` 插入，同一借阅同类型罚款只落一条；
- **活跃借阅唯一**：`borrows` 表生成列 `active_flag` + 唯一键 `uk_active_borrow(user_id, book_id, active_flag)`，同用户同书同时只能有一条未完结借阅；
- **借阅码序列分配**：`biz_sequence` 表按天原子自增（先 UPDATE 后 INSERT，避免锁升级死锁），替代 `MAX(borrow_no)+1`；
- **借阅申请串行化**：申请事务先对用户行 `FOR UPDATE` 再做额度/查重校验，配合死锁指数退避重试（最多 3 次），冲突返回 409 而非 500。

认证与凭据安全（V19 及相关改动）：

- **改密后旧 JWT 立即失效**：JWT 携带 `tv`（token version）claim，`users.token_version` 在改密时自增，`JwtInterceptor` 每次请求比对；
- **XFF 防伪造**：`LoginAttemptGuard` 仅在直连对端命中 `app.security.trusted-proxies` 白名单时采信 `X-Forwarded-For`，直连部署下伪造 XFF 无法绕过登录锁定；
- **SMTP 密码不回显**：邮件渠道查询接口不返回密码/授权码，保存留空表示保持原值。
