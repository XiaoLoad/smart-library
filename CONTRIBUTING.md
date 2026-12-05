# 贡献指南

感谢参与贡献！请遵循以下规范，所有约束均由本地 git 钩子与 CI 自动校验。

## 环境准备（一次性）

```bash
sh .githooks/install.sh
```

该命令启用两个本地钩子：

- **prepare-commit-msg**：`git commit`（无 `-m`）时根据暂存文件自动推断端 scope，写入草稿首行；
- **commit-msg**：校验提交信息格式，并比对 scope 与实际改动文件是否一致。

临时跳过校验：`SKIP_COMMIT_CHECK=1 git commit ...`（仅限极特殊情况）。

## 提交信息规范（Conventional Commits 1.0.0）

```
<type>(<scope>): <subject>

[body]
[footer]
```

- **type**：`feat` `fix` `perf` `refactor` `docs` `test` `build` `ci` `chore` `revert`
- **scope**（固定枚举）：`backend` `frontend` `miniprogram` `db` `ai` `rag` `spider` `docs` `ci`
  - 一个 commit 跨多端时取**主要变更端**，次要端在 body 中说明
  - `db`（Flyway 迁移）优先于 `backend`；AI/RAG 后端改动用 `ai`/`rag`
  - 本地钩子按改动路径推断 scope，与所填 scope 不一致会拒绝提交：`backend/src/main/resources/db/migration/` → `db`；`ai/rag/` 子包与 `Rag*Mapper.xml` → `rag`；`ai/` 其余子包、`Ai*Mapper.xml`、`resources/prompts/` → `ai`；`miniprogram-reader/` → `miniprogram`
- **subject**：中文动宾结构，≤60 字符，结尾不加句号
- **破坏性变更**：type 后加 `!`，并在 footer 写 `BREAKING CHANGE: <迁移说明>`

示例：

```
feat(miniprogram): 借阅页支持按状态筛选

fix(backend): 修复归还确认后可用库存未回增的问题
  Closes #42

feat(rag)!: 知识库分段结构变更，需执行 V9 迁移

BREAKING CHANGE: rag_segments 表结构变更，旧数据需重建索引
```

## 分支与合并

采用主干开发：`main` 是唯一长期分支，始终可发布，tag 只打在 main。本项目以单人维护为主，
采取「维护者直推、外部贡献走 PR」的方式（2026-12 起；原先「main 仅接受 PR + Squash Merge」的规定与实际操作不符，已废止）。

| 分支 | 用途 |
|---|---|
| `main` | 稳定分支。有写权限的维护者可直接推送（只允许快进）；其他贡献者通过 PR 合入 |
| `feat/xxx` `fix/xxx` `docs/xxx` | 短期开发分支（本地或 fork），合并后即删 |
| `hotfix/vX.Y.Z` | 从 tag 切出的紧急修复，需同时合回 main |

直推 main 的要求：

1. 先执行 `sh .githooks/install.sh` 启用本地钩子。直推不经过 CI 的 PR 标题校验，提交信息只由本地 `commit-msg` 钩子把关；
2. 只做快进推送（`git push origin main`），不强推、不改写已推送的历史；
3. 发版前确认推送后的 CI 全绿（见「版本与发版」）。

PR 要求（无写权限的贡献者）：

1. PR 内每个提交都符合 Conventional Commits（CI 校验 PR 标题）；
2. CI 全绿（按改动路径自动运行对应 job：`backend/**`→后端构建、`frontend/**`→前端构建、`miniprogram-reader/**`→小程序语法检查）；
3. 不要提交 `backend/uploads/`、`spider/data/`、`*.pyc` 等运行时/生成数据（卫生检查会拒绝）；
4. 合并方式用 **Rebase and merge** 或 **Create a merge commit**，不要用 Squash Merge：变更日志由 git-cliff 按提交生成，压成一个提交会丢失逐条记录。仅当 PR 内提交信息不规范时才用 Squash，并把 PR 标题写成规范的 commit 信息。

## 后端包结构与模块依赖规则（Package-by-Feature）

后端按业务模块分包（2026-12 重构），每个模块内按 controller/service/mapper/entity/dto 分层：

| 模块 | 职责 |
|---|---|
| `user` | 登录/JWT/微信登录/账号资料 |
| `book` | 图书、分类、公告、文件素材 |
| `borrow` | 借阅状态机、罚款、取书码 |
| `recommend` | 推荐引擎、图书向量（BookEmbeddingService 归此） |
| `notify` | 站内信、邮件、调度推送 |
| `ops` | 统计看板、系统设置、数据初始化 |
| `ai` | LLM/ASR/RAG/工具调用，内部按域组织（chat/confirm/tools/model/rag/prompt） |
| `common` / `config` / `security` | 跨模块横切，被所有模块依赖 |

**新增类的归属规则**：类属于哪个模块看它服务的业务；属于哪一层看它的角色（实体归所有权模块——谁负责写它归谁）。

**模块间依赖约束（目标状态——新代码必须遵守，存量逐步收敛）**：

1. 允许：`ai → book/borrow/user/...`（AI 工具查业务数据）；`recommend → book/borrow`；任意模块 → `common/config/security`；
2. 禁止：业务模块反向 import `ai.*`——AI 只能被 Controller 层触发，业务 Service 不感知 AI 存在；
3. 禁止：跨模块 import 别人的 `mapper/`——跨模块取数一律走对方 Service 公开方法；
4. 允许：跨模块 import `entity/`——实体是共享数据契约；
5. 跨模块共享的服务组件归主要消费方，次要方经接口引用（先例：BookEmbeddingService 归 recommend，rag 经接口引用）。

**关于存量代码**：以上约束是 Package-by-Feature 重构（2026-12）确定的目标状态，现有代码尚未全部满足，属于已知技术债，不要求一次性回改：

- 跨模块引用对方 `mapper/` 仍有存量，如 `BorrowService` 直接使用 `UserMapper`/`BookMapper`，统计、通知、配置模块也直接查多模块 mapper；
- `ops/service/LibraryConfigService` 作为配置门面聚合了 AI/ASR/RAG/Prompt 的配置服务，是规则 2 的既有豁免。

执行口径：**新增代码必须遵守**；改动到存量文件时，把本次触达的那部分顺手收敛（改到哪里收到哪里），并在提交说明中注明。

AI 域内部已按内聚组件拆分：`AiSessionService`（会话/记忆）、`AiFollowUpService`（建议追问）、
`AiConfirmationExecutor`（授权执行）、`AiToolGateway`（工具门面，业务依赖收敛点）、
`AiBranchService`（分支）、`support/ModelOutputSanitizer`（输出消毒）。
`AiService` 仅为门面 + chat() 编排主体，新功能不要往里加——会话/授权/追问/分支各有其位。

详见 `docs/后端模块化重构方案.md`。

## 数据库变更

- 只能新增 Flyway 迁移脚本 `backend/src/main/resources/db/migration/V{N}__desc.sql`，**禁止修改已发布的迁移**；
- 涉及 schema 不兼容变更时提交信息必须带 `!` 与 BREAKING CHANGE 说明。

## 版本与发版

版本号严格遵循 [语义化版本 2.0.0](https://semver.org/lang/zh-CN/)：

| 变更 | 版本递增 |
|---|---|
| BREAKING CHANGE | MAJOR（0.x 阶段为 MINOR） |
| `feat` | MINOR |
| `fix`/`perf` | PATCH |
| 仅 `docs`/`chore`/`ci` 等 | 不发版 |

发版流程：

1. 维护者确认 main CI 全绿；
2. 更新 `VERSION`、`backend/pom.xml`、`frontend/package.json` 三处版本一致（`VERSION` 为纯文本、不带 BOM，否则一致性校验失败）；
3. 提交 `chore: 发版 vX.Y.Z，同步三处版本号` 并打 tag，然后**分开推送，一次只推一个 tag**：

   ```bash
   git tag -a vX.Y.Z -m "vX.Y.Z"
   git push origin main
   git push origin vX.Y.Z
   ```

4. GitHub Actions 自动完成：版本一致性校验 → 三端构建 → git-cliff 生成变更日志 → 创建 GitHub Release（附 jar/dist 产物与校验和）；
5. 发版后核对：Release 列表里的产物与变更日志、README 版本徽章、`VERSION`/`pom.xml`/`package.json`/tag 四处一致（徽章由机器人提交到 main，本地需 `git pull`）。

**tag 推送红线**（2026-11-16 事故教训）：

- 禁止 `git push origin main --tags` 或 `git push --tags` 全量推送。本地历史 tag 会被一并推上远程，旧 tag 同样会触发 Release 流水线；
- 多个 tag 同时推送会并行触发多条 Release 流水线，徽章同步（直接推 main）互相竞争，导致 `fetch first` 失败；
- 误触发后的处理：先 `gh release delete <tag> --yes` 删除错误的 Release（远程 tag 保留作历史锚点），再 `git pull` 同步机器人提交，修正 README 徽章后单独提交推送。

预发布版本使用 `-alpha.N` / `-beta.N` / `-rc.N` 标识（如 `v1.0.0-rc.1`），Release 自动标记为预发布。
