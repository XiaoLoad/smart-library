<div align="center">

<img src="docs/images/logo.svg" alt="智慧图书借阅管理系统" width="96" />

# 智慧图书借阅管理系统

**一个面向毕业设计/学科竞赛的全栈实践项目：以 Web 端与服务端为主，附微信小程序读者端，内置 AI 助手。**

以 Spring Boot 3 服务端 + Vue 3 Web 端为主体（另含一个维护节奏较慢的微信小程序读者端），内置 AI 助手（LangChain4j + RAG 知识库）。

![Version](https://img.shields.io/badge/version-1.5.0-0969DA?logo=semanticrelease&logoColor=white) ![License](https://img.shields.io/badge/license-MIT-green) ![Java](https://img.shields.io/badge/Java-22-007396?logo=openjdk&logoColor=white) ![Spring Boot](https://img.shields.io/badge/Spring%20Boot-3.3-6DB33F?logo=springboot&logoColor=white) ![MyBatis](https://img.shields.io/badge/MyBatis-3.x-000000?logo=mybatis&logoColor=white) ![MySQL](https://img.shields.io/badge/MySQL-8.0-4479A1?logo=mysql&logoColor=white) ![Flyway](https://img.shields.io/badge/Flyway-migration-CC0200?logo=flyway&logoColor=white) ![LangChain4j](https://img.shields.io/badge/LangChain4j-1.22-E25A1C?logoColor=white) ![Vue 3](https://img.shields.io/badge/Vue-3-4FC08D?logo=vuedotjs&logoColor=white) ![Vite](https://img.shields.io/badge/Vite-8-646CFF?logo=vite&logoColor=white) ![Element Plus](https://img.shields.io/badge/Element%20Plus-2.x-409EFF?logo=element&logoColor=white) ![Pinia](https://img.shields.io/badge/Pinia-4-FFD859?logo=pinia&logoColor=black) ![ECharts](https://img.shields.io/badge/ECharts-6-AA344D?logo=apacheecharts&logoColor=white) ![WeChat](https://img.shields.io/badge/微信小程序-原生-07C160?logo=wechat&logoColor=white) ![pnpm](https://img.shields.io/badge/pnpm-ready-F69220?logo=pnpm&logoColor=white)

[功能特性](#功能特性) · [技术架构](#技术架构) · [快速开始](#快速开始) · [环境配置](#环境配置) · [项目结构](#项目结构) · [团队信息](#团队信息) · [参与贡献](#参与贡献)

**功能演示视频：** [哔哩哔哩 · 智慧图书借阅管理系统](https://www.bilibili.com/video/BV1RWs16DEPQ?vd_source=ace97737320fcbe512a1bea6841d8023)

**> 重要提示：本项目为毕业设计与学科竞赛作品，仅供学习交流，未经过生产环境验证。功能以演示完整度为目标，安全加固、容错与性能均未按商业标准打磨，请勿直接用于真实图书馆业务。使用前请备份数据；如遇到问题，欢迎到 [Issues](../../issues) 提交反馈。首次启动后端时 Flyway 会自动建库表并写入种子数据，无需手动执行 SQL。**

</div>

---

## 功能特性

> 当前开发重心为 **Web 端与服务端**：下面列出的是已实现并可演示的能力。微信小程序读者端为早期版本，仍在维护但迭代较慢，本文档仅在快速开始中保留最小启动步骤。

### 馆藏与检索

- **分类管理**：多级分类树，新增 / 编辑 / 启停 / 删除，可按分类过滤馆藏。
- **图书管理**：书名 / 作者 / ISBN 检索，新增与编辑，馆藏位置、总册数与可借册数台账，图书详情页。
- **封面多通道**：支持外链封面与本地上传，列表 / 详情 / 排行统一渲染，无封面时回落为首字占位。
- **AI 智能检索联动**：在馆藏页用自然语言发起检索，结果回填为图书列表（顶部 AI 结果条），可一键返回普通检索。

### 借阅与流通

- **全流程状态机**：申请 → 取书码（扫码枪或手工输入借阅码出库）→ 借阅中 → 续借 → 归还申请 → 柜台确认 / 驳回，状态流转与逾期口径统一由服务端裁决。状态迁移统一条件更新（CAS）+ 数据库约束兜底（V18），并发归还确认 / 抢库存 / 续借 / 取书均只成功一次，不会重复加库存或重复生成罚款。
- **待取书取消**：未取书的待取书记录支持读者本人或管理员主动取消（AI 助手也可代办），条件更新保证与取书确认并发时只成功一次，库存只回补一次。
- **柜台效率工具**：扫码枪 / 手工输入借阅码办理、批量办理、批量催还、归还确认与驳回。
- **额度与规则**：按角色配置可借册数、借阅天数与续借规则；逾期未还拦截口径由服务端统一裁决，每日滞纳金费率可在管理端调整。
- **罚款**：逾期自动结算，罚款列表与缴纳确认（记录制，不接入第三方支付），管理端可看全馆未缴罚款汇总。

### 通知与公告

- **催还通知**：站内信 + 邮件（SMTP）双通道，支持到期前提醒与逾期 D1 / D3 / D7 分级规则，渠道与文案可配置。
- **通知运营**：发送状态跟踪（待发送 / 已发送 / 失败 / 跳过）、失败重发、手动触发，便于演示与排错。
- **公告**：发布、置顶、删除，概览页展示最新馆讯。
- **站内通知**：顶栏未读数、通知抽屉、单条 / 全部已读。

### AI 助手

- **流式对话**：SSE 逐段返回，深度思考（思维链）流式展开、回答完成后自动收起（可随时手动展开），支持停止生成（服务端取消本轮并记入轨迹）、会话管理（新建 / 删除 / 自动标题，管理模式可批量删除）。
- **Agent 决策时间线**：思维链旁白与工具卡片交替呈现决策链，运行态保持展开看实时进度，结束后折叠为计数汇总行。
- **消息分支导航**：编辑重发 / 重新生成自动产生兄弟分支，分支条可在不同轮次结果间切换；多渠道尝试支持回放。
- **建议追问**：每轮回答结束后生成 3 条推荐追问（灰字 chips），点击即作为新消息发送。
- **语音输入**：AI 对话支持语音录入，经多渠道云端 ASR 转写为文本（管理端可配置渠道与优先级）。
- **分角色工具调用**：管理员工具（馆藏 / 借阅 / 读者 / 统计 / 柜台办理 / 批量催还 / 受控数据分析）与读者工具（我的借阅 / 罚款 / 额度 / 通知 / 推荐 / 借阅·续借·归还·取消待取书申请 / 书单生成与对话调整 / 已保存书单查看与编辑删除）隔离，避免越权查询；图书检索拆分为关键词与语义两套工具。
- **写操作授权门禁**：授权卡逐笔确认、批量授权、自动执行（仅管理员）；决策结果落库，刷新或切换会话后仍可回看，并支持会话级白名单；授权续跑由服务端恢复本轮消息与工具上下文（V23）。
- **生成式 UI 卡片**：查询结果以内联卡片渲染（书籍、借阅单、图表、分析结果、已保存书单列表与详情等），随消息持久化，跨会话常驻；图书卡支持跳转详情、点击借阅直接发起授权流程，多卡同轮按条目重叠率自动合并去重；已保存书单卡支持查看进度、单本借阅，从 AI 助手页或悬浮球打开书单详情后按原路返回。
- **全站 AI 悬浮球**：除 AI 助手页外的任意页面可唤起 AI 会话；在馆藏页触发的检索会回填图书列表，避免误触发筛选。
- **RAG 知识库**：文档上传 / 文本录入、启用停用、片段查看、单文档重建与全量重建、检索命中测试、RAG 参数配置；检索改为工具调用，引用来源随助手消息落库（V22），回答正文带引用编号角标，点击展开对应来源片段，加载历史消息也能重建角标；馆规文档由管理员在「知识库」页维护（本地 `rag-docs/` 为维护者自用资料，不入库）。
- **受控数据分析**：管理员可用自然语言发起聚合、分组、对比、趋势分析（如各院系借阅量、未缴罚款汇总），模型只能查询专用只读分析视图（V24，不含密码 / 邮箱 / 手机号 / openid / token 等敏感列），SQL 经 JSqlParser 守卫与只读会话执行，结果以分析卡片渲染；可配置独立只读账号 `DB_ANALYTICS_*`。
- **AI 安全加固**：提示词注入防护、高影响工具保留确认、工具返回的学号 / 工号 / 登录账号默认掩码；输出前校验拦截“未调用写工具却声称已发起授权/已弹卡”的虚假承诺，命中后触发一次纠偏重试，仍未调用则替换为如实提示；草稿定位只认本对话快照，不跨会话回退旧草稿。
- **Agent 运行日志**：可视化查看工具调用序列、授权门禁触发与 asked / decided 审计事件、耗时与结果。
- **接口治理**：AI 对话含授权续跑（10 次/分）、授权确认（20 次/分）、ASR 转写（12 次/分）与 AI 书单生成（5 次/分）独立限流；模型请求与响应日志可通过 `application.yml` 的 `app.ai.log-requests / log-responses` 配置开关。

### 智能推荐

- **三层混合推荐引擎**：借阅共现协同过滤（ItemCF）、向量语义相似与画像热门兜底三层融合，为每位读者生成差异化书单；AI 助手的图书推荐工具共用同一引擎。
- **推荐展示位**：概览页推荐卡片轮播、图书详情页「读过此书的人还读」互跳，封面加载失败自动降级为首字占位。

### 读者书单与阅读线

- **私有书单**：读者（教师 / 学生）可创建、编辑、删除书单，按阅读线阶段批量加书并调整阶段与顺序；仅本人可见，服务端校验图书存在且在架，已读过的书直接计入完成。
- **阅读进度与 3D 档案书架**：阅读进度由借阅记录实时推导、不单独落库；书单中心提供封面墙、分段筛选，详情页为 3D 档案书架（V20）。
- **AI 书单生成与对话调整**：按借阅历史与主题生成书单预览，可在 AI 对话中继续增删、替换或调整阶段；草稿落库按 `draftId` 复用并带版本号，确认保存幂等（V25）。
- **已保存书单的对话管理**：在 AI 助手中可查询「我的书单」、查看书单详情（阅读进度、阶段书目、可借状态与借阅记录），并修改标题 / 简介 / 导读、阶段名称与目标、增删书目、调整推荐理由与阶段顺序、删除书单；借阅书单里的图书复用统一授权门禁（`applyBorrow`）。编辑与删除写操作全部登记白名单并弹出授权卡，批量精简可在同一轮一次发起齐全部移除卡；服务端按会话归属校验（非本人 404 隔离），模型输出前校验拦截虚假授权承诺。

### 平台与工程

- **权限与安全**：JWT 鉴权（改密后旧 token 立即失效）、登录失败锁定（可配置可信代理白名单，直连部署防伪造 XFF 绕过）、CORS 白名单、统一返回体、出站地址 SSRF 校验（AI/ASR 渠道拦截内网与云元数据地址）。
- **系统设置**：账户安全、AI 服务渠道（多渠道路由 / 优先级 / 连通性测试 / 拉取模型）、语音识别（ASR）渠道（多渠道云端转写 / 优先级）、借阅额度、逾期罚款、AI 人设、催还规则、邮件渠道（密码不回显，留空表示不修改）。
- **读者管理**：教师 / 学生 / 管理员三类角色，新增 / 编辑 / 状态维护、读者详情；超级管理（`user_type=4`）为演示后门身份，仅由环境变量创建，普通管理员不可查看或编辑。
- **演示数据（可选，仅演示环境）**：配置 `SUPER_ADMIN_USERNAME` / `SUPER_ADMIN_PASSWORD` 后启用超级管理账号，登录可进入「演示数据」页（`/demo/data`）造演示借阅（借阅中 / 已逾期 / 逾期已归还含罚款）、查看与清理；未配置密码时后门账号保持禁用或不存在，代码与迁移不保存明文凭据；演示记录以 `borrows.is_demo` 标记（V26）。
- **数据可视化**：管理员与读者双视角仪表盘（概览指标、借阅趋势、在办状态、馆藏分类、借阅热门、馆讯）。
- **数据库版本化**：Flyway 迁移是库结构唯一事实来源（V1–V26，含种子数据，首次启动自动建库），借阅/罚款链路由条件更新 + 唯一键 + CHECK 约束保证并发一致性。
- **工程化**：前后端代码规范检查（ESLint / Checkstyle，管魔数与文件长度）、约定式提交钩子、CI 校验、tag 触发构建与自动 Release、深色主题与响应式布局。

## 技术架构

### 整体架构

```mermaid
flowchart LR
  subgraph client["客户端"]
    W["Web 端（Vue 3）<br/>管理端 + 读者端"]
    M["微信小程序读者端<br/>（低频维护）"]
  end

  subgraph backend["Spring Boot 3 后端（/api）"]
    SEC["安全层<br/>JWT 鉴权 · AI 限流 · CORS"]
    API["接口层<br/>REST + SSE 流式"]
    BIZ["业务服务层<br/>馆藏 / 借阅 / 罚款 / 通知 / 统计 / 书单"]
    AGENT["AI Agent 层<br/>工具注册 · 授权门禁 · 运行轨迹"]
    RAG["RAG 索引<br/>本地中文向量检索"]
  end

  DB[("MySQL 8<br/>Flyway 迁移 + 种子数据")]

  W -->|HTTPS /api| SEC
  M -->|HTTPS /api| SEC
  SEC --> API --> BIZ --> DB
  API --> AGENT
  AGENT --> BIZ
  AGENT --> RAG
```

### 后端分层

| 层 | 目录 | 职责 |
|---|---|---|
| 接口层 | 各业务模块内 `controller/` | REST 接口与 SSE 流式对话（`POST /api/ai/chat`、`POST /api/ai/chat/resume`） |
| 业务层 | 各业务模块内 `service/` | 借阅状态机、罚款结算、通知投递、统计口径、书单、AI 编排 |
| 数据层 | 各业务模块内 `mapper/` + `resources/mapper/*.xml` | MyBatis SQL 映射，统一走 XML 便于审查 |
| 领域对象 | 各业务模块内 `entity/` `dto/` | 表实体、请求/响应模型 |
| 基础设施 | `config/` `security/` `common/` | JWT 过滤器、AI 限流拦截器、CORS、统一返回体 |
| 数据迁移 | `resources/db/migration/` | Flyway 为库结构唯一事实来源（V1–V26，含种子数据） |

### AI Agent 与 RAG 链路

1. **流式对话**：`POST /api/ai/chat` 返回 `text/event-stream`，前端逐段渲染；
2. **工具调用**：`AiToolRegistry` 注册工具，按角色拆分为 `AdminTools`（馆藏/借阅/读者/统计查询、柜台与批量办理、批量催还、受控数据分析）、`ReaderTools`（个人借阅、罚款、额度、通知、推荐、借书/续借/归还/取消待取书）、`ReaderBookListTools`（AI 书单生成/调整/保存）、`ReaderSavedBookListTools`（已保存书单列表/详情）、`ReaderSavedBookListEditTools`（已保存书单信息/阶段/书目/顺序编辑与删除，写操作走授权门禁），图书检索拆分为关键词与语义两套工具，共用 `BaseLibraryTools`/`CommonTools`；
3. **写操作门禁**：写类工具不直接执行，先生成授权卡（单条/批量），用户确认后由服务端按令牌执行；授权续跑改由服务端 `POST /api/ai/chat/resume` 恢复本轮消息与工具上下文（V23）；`PermissionMode` 提供逐笔确认 / 批量授权 / 自动执行（仅管理员）三档，`AiSessionAllowService` 支持会话级白名单；对未调用写工具却声称已发起授权的回复做输出前校验与一次纠偏重试；
4. **运行轨迹**：每次工具调用与授权决策写入 `ai_agent_traces`（含授权 asked / decided 审计事件对，支持用户停止的 `cancelled` 状态），管理端「Agent 日志」页可查看；
5. **RAG 知识库**：管理员在「知识库」页上传或录入馆规文档，分块后由本地 `bge-small-zh-v1.5` 中文向量模型（ONNX，零 API 成本）计算向量并落库 `rag_segments`，对话中由 `searchLibraryRules` 工具按角色范围检索，引用来源随助手消息落库（V22，进程内检索）；
6. **模型渠道**：管理端「系统设置 → AI 渠道」按优先级维护 OpenAI 兼容渠道（DeepSeek / 通义千问 / Kimi 等），配置 provider / apiKey / model / endpoint，Key 存库且接口返回脱敏；渠道地址保存与请求时经 `OutboundUrlGuard` 做 SSRF 校验（默认拦截内网/回环/云元数据地址）。

### 各端职责

| 端 | 用户 | 主要能力 |
|---|---|---|
| Web 管理端（主力） | 管理员 | 馆藏 / 分类 / 读者 / 借阅 / 罚款 / 公告管理，AI 服务渠道与知识库、Agent 日志、系统设置、仪表盘 |
| Web 管理端（演示后门） | 超级管理（`user_type=4`） | 演示数据造数与清理（`/demo/data`），其余管理权限同管理员；仅由环境变量启用 |
| Web 读者端（主力） | 教师 / 学生 | 馆藏检索、借阅申请与续借、待取书取消、读者书单与阅读线（AI 生成书单）、罚款查询、公告、AI 助手 |
| 小程序读者端（低频） | 教师 / 学生 | 书库浏览、借阅记录、罚款、消息、AI 助手（覆盖阅读核心场景，迭代较慢） |

> 小程序端目前仅做必要维护，新增功能优先在 Web 端与服务端落地。生产部署只需 Web 端 + 服务端即可完整演示。

### 技术栈

| 端 | 技术 |
|---|---|
| 后端 | Java 22 · Spring Boot 3.3 · MyBatis · MySQL 8 · Flyway · LangChain4j 1.22 · JSqlParser · Knife4j · JJWT · JavaMail |
| Web 前端 | Vue 3 · Vite 8 · Element Plus · Pinia · ECharts 6 · Three.js · markdown-it · ESLint 9 |
| 小程序 | 微信原生小程序（自定义 tabBar、分包加载，维护节奏较慢） |

## 快速开始

### 环境要求

- JDK 22（若本机只有 JDK 21，可加 `-Dmaven.compiler.release=21` 编译）、Maven 3.9+
- Node.js 20.19+ 或 22.12+（Vite 8 的 engines 要求）、pnpm
- MySQL 8.0
- 微信开发者工具（仅小程序端）

### 1. 后端

```bash
cd backend
# 复制环境变量模板并填入数据库密码、JWT secret（.env 已被 .gitignore 忽略，不会提交）
cp .env.example .env
mvn spring-boot:run
```

> 首次启动前必填 `DB_PASSWORD` 与 `JWT_SECRET`（缺失时后端拒绝启动，模板内有生成指引）；微信小程序配置可留空。后端自动读取 `backend/.env`，也可改用环境变量注入。
>
> 数据库无需手动创建：JDBC 连接带了 `createDatabaseIfNotExist=true`，Flyway 会在首次启动时自动建表并写入种子数据。

### 2. Web 前端

```bash
cd frontend
pnpm install
pnpm dev
# 默认 http://localhost:5173，/api 由 Vite 代理到 http://127.0.0.1:8090
```

### 3. 微信小程序（可选，低频维护）

> 小程序端不是演示必需项，Web 端 + 服务端即可完整跑通业务流程；小程序端目前仅做必要维护。

用微信开发者工具导入 `miniprogram-reader/` 目录：

1. 在 `project.config.json` 中配置自己的 appid；
2. 修改 `miniprogram-reader/utils/core/config.js` 的 `DEV_ORIGIN` 为后端所在机器的局域网地址（如 `http://192.168.1.200:8090`）；
3. 开发者工具勾选「不校验合法域名」即可用 http 调试本机后端；正式版需 HTTPS 域名并在小程序后台登记。

## 环境配置

### 环境变量清单

模板文件：[.env.example](./.env.example)（仓库根）与 [backend/.env.example](./backend/.env.example)，变量项一致（注释措辞略有差异），复制任意一份为 `.env` 放在 `backend/` 或仓库根均可（后端两处都会读取）。模板只收录必填与常用项，下表里的 `SERVER_PORT`、`VITE_BACKEND_TARGET` 按需自行补入。

| 变量 | 必填 | 默认值 | 说明 |
|---|---|---|---|
| `SERVER_PORT` | 否 | `8090` | 后端端口，统一前缀 `/api` |
| `DB_HOST` | 否 | `localhost` | MySQL 主机 |
| `DB_PORT` | 否 | `3306` | MySQL 端口 |
| `DB_USERNAME` | 否 | `root` | MySQL 用户名 |
| `DB_PASSWORD` | **是** | — | MySQL 密码，缺失后端拒绝启动 |
| `DB_ANALYTICS_URL` | 否 | 空 | 管理员自由分析（Text-to-SQL）专用只读数据库连接；留空时复用上方 `DB_*` 主库配置，执行层仍强制只读会话与 SQL 守卫 |
| `DB_ANALYTICS_USERNAME` | 否 | 空 | 分析只读账号，建议仅授予分析视图 SELECT 权限 |
| `DB_ANALYTICS_PASSWORD` | 否 | 空 | 分析只读账号密码 |
| `JWT_SECRET` | **是** | — | HS256 密钥，需 ≥32 字节随机串（`openssl rand -base64 48`） |
| `JWT_EXPIRE_MS` | 否 | `86400000` | Token 有效期（毫秒），默认 24 小时 |
| `WECHAT_APPID` | 否 | 空 | 小程序 AppID；留空不影响 Web 端启动，仅小程序登录不可用 |
| `WECHAT_SECRET` | 否 | 空 | 小程序 AppSecret，同上 |
| `SUPER_ADMIN_USERNAME` | 否 | `super_admin` | 演示后门超级管理登录账号；`SUPER_ADMIN_PASSWORD` 为空时账号保持禁用/不存在 |
| `SUPER_ADMIN_PASSWORD` | 否 | 空 | 超级管理密码；仅演示环境使用，留空不启用，修改后重启生效且旧 token 失效 |
| `VITE_BACKEND_TARGET` | 否 | `http://127.0.0.1:8090` | 前端开发代理目标，写在 `frontend/.env.local` |

> AI 模型的 provider / apiKey / model / endpoint **不通过环境变量配置**，在管理端「系统设置 → AI 渠道」写入数据库（Key 脱敏返回）。
> 主配置默认关闭接口文档与 AI 请求日志；本地开发默认 `dev` profile 会开启它们，生产请使用 `--spring.profiles.active=prod`（文档路径返回 404、SQL/AI 日志关闭）。

### 运行 Profile 与安全开关

| 配置 | 默认 | 说明 |
|---|---|---|
| `spring.profiles.active` | `dev`（`SPRING_PROFILES_ACTIVE` 可覆盖） | `dev` 开启接口文档与 SQL/AI 调试日志；`prod` 显式关闭全部调试面 |
| `app.security.trusted-proxies` | 空 | 可信反向代理白名单（IPv4/CIDR）。为空时不信任 `X-Forwarded-For`，防伪造绕过登录锁定；有 Nginx 等反代时把代理地址加入 |
| `app.outbound.allowed-hosts` | 空 | AI/ASR 出站域名白名单（支持子域），为空不限域名但仍拦截内网地址 |
| `app.outbound.allow-private` | `false` | 允许访问内网/本机地址（本地 Ollama 等自建模型才开启） |
| 接口文档 | 关闭 | 仅 `dev` 开启 `/doc.html`、`/v3/api-docs`；关闭时这些路径直接 404 |

### 依赖清单

| 端 | 依赖清单文件 | 关键依赖 |
|---|---|---|
| 后端 | [backend/pom.xml](./backend/pom.xml) | Spring Boot 3.3.5、mybatis-spring-boot-starter 3.0.4、pagehelper 2.1.0、flyway-core/mysql、mysql-connector-j、jjwt 0.12.6、langchain4j 1.22.0、langchain4j-embeddings-bge-small-zh-v15-q、jsqlparser 5.1（分析 SQL 守卫）、knife4j 4.5.0（OpenAPI 文档）、spring-boot-starter-mail |
| Web 前端 | [frontend/package.json](./frontend/package.json) + `pnpm-lock.yaml` | vue 3.5、vite 8、element-plus 2.14、pinia 4、echarts 6 / vue-echarts、three（3D 书架与三维舞台）、gsap 3、axios、markdown-it、highlight.js、qrcode；开发依赖 eslint 9、eslint-plugin-vue（代码规范检查） |
| 小程序 | [miniprogram-reader/package.json](./miniprogram-reader/package.json) | 微信原生运行时；唯一第三方依赖 `marked`（Markdown 渲染，可选，缺失时降级纯文本），`miniprogram_npm/` 由开发者工具「构建 npm」生成，不入库 |

### 端口与网络

| 服务 | 端口 | 说明 |
|---|---|---|
| 后端 | `8090`（`/api` 前缀） | 避开常被占用的 8080/8081，可用 `SERVER_PORT` 覆盖 |
| 前端开发服务器 | `5173` | `/api` 反向代理到后端，支持局域网访问 |
| MySQL | `3306` | 库名 `library_db`，首次启动自动创建 |

### AI 服务渠道配置（可选）

AI 助手需要至少一条可用渠道，否则对话会返回未配置提示：

1. 管理员登录 → 系统设置 → AI 渠道 → 新增渠道；
2. 填写 provider（OpenAI 兼容服务）、endpoint、model 与 apiKey；
3. 保存后可「测试」连通性并拉取模型列表；渠道按列表顺序生效，停用自动跳过。

## 项目结构

```text
smart-library/
├── backend/                         # Spring Boot 后端：按业务模块分包，模块内为 controller / service / mapper / entity / dto
│   ├── checkstyle.xml               # Checkstyle 规则：魔数 + 文件/方法长度
│   ├── checkstyle-suppressions.xml  # 存量豁免清单
│   └── src/main/
│       ├── java/com/library/
│       │   ├── user/                # 登录、微信登录、账号资料
│       │   ├── book/                # 图书、分类、公告、文件素材
│       │   ├── borrow/              # 借阅状态机、罚款、取书码
│       │   ├── booklist/            # 读者书单、阅读线、AI 书单草稿与已保存书单编辑
│       │   ├── recommend/           # 推荐引擎、图书向量
│       │   ├── notify/              # 站内信、邮件、调度推送
│       │   ├── ops/                 # 统计看板、系统设置、数据初始化
│       │   ├── ai/                  # LLM / ASR / RAG / 工具调用
│       │   └── common/ config/ security/   # 跨模块横切：统一返回体与异常、JWT、限流
│       └── resources/
│           ├── db/migration/        # Flyway 迁移脚本（自动建库 + 种子数据）
│           ├── mapper/              # MyBatis XML
│           └── prompts/             # AI 人设提示词
├── frontend/                        # Vue 3 管理端 + 读者端 Web
│   ├── eslint.config.js             # ESLint 规则与存量豁免基线：魔数 + 文件长度
│   └── src/
│       ├── views/                   # 页面（仪表盘、图书、借阅、读者书单、AI 助手、系统设置等）
│       ├── components/              # 通用组件与 AI 组件
│       ├── stores/ api/ router/ layout/ styles/
├── miniprogram-reader/              # 微信小程序读者端（低频维护，可选部署）
├── .githooks/                       # 提交规范钩子（自动 scope 推断 + 校验）
├── .github/                         # CI/CD 工作流与 git-cliff 配置
└── docs/images/                     # 图片资源（logo 等；设计文档不入库）
```

## 团队信息

| 项目 | 内容 |
|---|---|
| 参赛赛事 | 第九届传智杯全国大学生数智创新与 AI 应用大赛 |
| 团队名称 | 天天向上 |
| 学校 / 学院 | 重庆城市科技学院 |
| 指导教师 | 左亚玲、冉苗 |
| 团队成员 | 肖街伟、刘丹亚、刘欣悦 |

## 参与贡献

```bash
sh .githooks/install.sh    # 启用提交规范钩子（首次克隆后执行一次）
```

提交信息遵循约定式提交（`feat` / `fix` / `perf` / `refactor` / `docs` / `test` / `build` / `ci` / `chore` / `revert`），scope 固定枚举并由钩子自动推断，CHANGELOG 由 [git-cliff](https://github.com/orhun/git-cliff) 在发版时自动生成。详见 [CONTRIBUTING.md](./CONTRIBUTING.md)。

代码规范由工具强制：前端 `pnpm lint`，后端随 `mvn verify` 执行 Checkstyle，只管魔数与文件长度，口径见 CONTRIBUTING 的「代码规范检查」一节。

## 更新日志

见 [Releases](../../releases)（tag 触发 CI 自动构建发布产物并生成变更日志）。

## License

[MIT](./LICENSE)
