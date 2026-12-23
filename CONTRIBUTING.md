# 贡献指南

感谢参与贡献！请遵循以下规范，所有约束均由本地 git 钩子与 CI 自动校验。

## 环境准备（一次性）

```bash
sh .githooks/install.sh
```

该命令启用两个本地钩子：

- **prepare-commit-msg**：`git commit`（无 `-m`）时根据暂存文件自动推断端 scope，在草稿顶部写入提示行；
- **commit-msg**：校验提交信息格式，并比对 scope 与实际改动文件是否一致。

校验规则只在 `.githooks/convention.mjs` 定义一处，钩子与 CI 共用。`core.hooksPath` 是本地配置，重新克隆后需要再执行一次安装命令。

临时跳过校验：`SKIP_COMMIT_CHECK=1 git commit ...`（仅限极特殊情况）。

## 提交信息规范（Conventional Commits 1.0.0）

```
<type>(<scope>): <subject>

[body]
[footer]
```

### type

| type | 用于 | 版本影响 |
|---|---|---|
| `feat` | 新增功能 | MINOR |
| `fix` | 修正错误行为（含安全漏洞、并发缺陷） | PATCH |
| `perf` | 行为不变，提升性能 | PATCH |
| `refactor` | 既不修 bug 也不加功能的改动，含纯格式整理 | 不发版 |
| `test` | 只动测试 | 不发版 |
| `docs` | 只动文档 | 不发版 |
| `build` | 构建系统与依赖（`pom.xml`、`package.json`） | 不发版 |
| `ci` | 流水线、钩子、发版配置（`.github/`、`.githooks/`） | 不发版 |
| `chore` | 其余：发版提交、合并提交、仓库配置 | 不发版 |
| `revert` | 回滚先前的提交 | 随被回滚的类型 |

### scope

受影响的端或模块，固定枚举：`backend` `frontend` `miniprogram` `db` `ai` `rag` `spider` `docs` `ci` `release`

- 改动代码的 type（`feat` `fix` `perf` `refactor` `test` `build`）必须带 scope，其余 type 可省略
- 一个 commit 跨多端时取**主要变更端**（改动文件最多的那端），次要端在 body 中说明
- `db`（Flyway 迁移）优先于 `backend`；AI/RAG 后端改动用 `ai`/`rag`
- `release` 只用于发版提交（见「版本与发版」）
- 本地钩子按改动路径推断 scope，与所填 scope 不一致会拒绝提交。下表自上而下匹配，先命中者生效：

| 改动路径 | 推断为 |
|---|---|
| `.github/`、`.githooks/` | `ci` |
| `backend/src/main/resources/db/` | `db` |
| `backend/…/ai/rag/`、`Rag*Mapper.xml` | `rag` |
| `backend/…/ai/` 其余子包、`Ai*Mapper.xml`、`resources/prompts/` | `ai` |
| `backend/` 其余 | `backend` |
| `frontend/` | `frontend` |
| `miniprogram-reader/` | `miniprogram` |
| `spider/`、`rag-docs/` | `spider` |
| `docs/`、未归入其他端的 `*.md` | `docs` |
| `VERSION` | `release` |
| 其余（`.gitignore`、`LICENSE`、`.env.example` 等） | 不推断，省略 scope |

### subject、body 与 footer

- **subject**：中文动宾结构，说明「做了什么」，不超过 50 字符，结尾不加句号。整个首行建议不超过 72 列显示宽度（汉字算 2 列），超出时钩子告警
- **body**（可选）：说明「为什么改」。建议写三段：背景与动机、分条列出的改动、验证结果。验证只写实际执行过的命令和结果，没有执行就写「未验证」。每行不超过 72 列
- **footer**：`BREAKING CHANGE: <说明>`、`Closes #N`、`Refs #N`

**破坏性变更**：`!` 与 `BREAKING CHANGE` 脚注必须同时写——`!` 让人在单行日志里一眼看到，脚注承载迁移方法，缺任何一处都会被钩子拒绝。

**不署名**：AI 参与的提交不加 `Co-authored-by: <AI 工具>`、`Assisted-by:`、`Generated with` 之类的脚注，工具自动追加的在提交前删除（钩子按已知 AI 工具名单拦截）。人与人协作的 `Co-authored-by` 不受影响。

**回滚**：写成 `revert(<scope>): <被回滚提交的 subject>`，正文写明被回滚的提交和原因。Git 默认的 `Revert "…"` 会被钩子拒绝，因为它不会进入变更日志的「回滚」分组：

```
revert(frontend): 图书分类页改为索引栏加目录布局

This reverts commit 6c92ffb.
窄屏下索引栏遮挡列表，先恢复表格布局。
```

### 提交粒度

一个提交只做一类事：重构与修复分开提交，格式整理不混进逻辑改动。同时符合多个 type 时先拆分；确实拆不开的，取对版本号影响更大的 type。

### 示例

```
fix(backend): 修复归还确认后可用库存未回增的问题

归还确认成功后没有回增 available 字段，下次借阅仍显示旧库存。

Closes #42
```

```
feat(db)!: 借阅与罚款记录新增唯一键（V18）

并发申请会写入重复的借阅记录，应用层校验挡不住。

- V18 为 borrows、fines 增加唯一键

BREAKING CHANGE: 旧库若已有重复记录，迁移会失败；升级前先按 backend/README.md「升级须知」清理。
```

## 分支与合并

采用主干开发：`main` 是唯一长期分支，始终可发布，tag 只打在 main。本项目以单人维护为主，
采取「维护者直推、外部贡献走 PR」的方式（2026-12 起；原先「main 仅接受 PR + Squash Merge」的规定与实际操作不符，已废止）。

`main` 是稳定分支：有写权限的维护者可直接推送（只允许快进）；其他贡献者通过 PR 合入。

**何时开分支**

| 改动 | 做法 |
|---|---|
| 小改动：预计 1–2 个提交，一次做完 | 直接在 `main` 上提交 |
| 大改动：3 个提交以上、跨多次会话、重构或有回退风险 | 从 `main` 切短期分支，合并后即删 |

分支命名为 `<type>/<描述>`：前缀取 commit type（`feat` `fix` `refactor` `perf` `docs` `test` `build` `ci` `chore`），
描述用小写 kebab-case 英文，不带日期，例如 `feat/ai-asr-cloud-channels`、`refactor/package-by-feature`。
分支合并前先 rebase 到最新 `main` 并确认本地构建通过，合并后立即删除。

**合并方式**

- 单提交分支快进合入，不产生合并提交；
- 多提交分支用 `git merge --no-ff`，合并提交作为一个功能的整体回滚单元保留；
- 合并提交的信息写成 `chore: 合并 <分支名>（<一句话摘要>）`，例如 `chore: 合并 refactor/package-by-feature（后端 Package-by-Feature 模块化重构）`。

**紧急修复**

日常修复直接在 `main` 上做，随下一个 PATCH 版本发出。只有需要给已发布的旧版本单独出补丁时才用 `hotfix/vX.Y.Z`：
从对应 tag 切出，提交 `fix(...)`，按「版本与发版」在该分支上完成发版提交与打 tag，最后用 `git cherry-pick` 把修复提交带回 `main`。

直推 main 的要求：

1. 先执行 `sh .githooks/install.sh` 启用本地钩子（钩子路径是本地配置，重新克隆后要再执行一次）。直推不经过 CI 的 PR 标题校验，提交信息由本地 `commit-msg` 钩子把关；CI 在推送后扫描新提交并告警，不拦截；
2. 只做快进推送（`git push origin main`），不强推、不改写已推送的历史；
3. 发版前确认推送后的 CI 全绿（见「版本与发版」）。

PR 要求（无写权限的贡献者）：

1. PR 标题符合 Conventional Commits（CI 校验标题），PR 内每个提交同样符合规范；
2. CI 全绿（按改动路径自动运行对应 job：`backend/**`→后端构建含 Checkstyle、`frontend/**`→前端 lint 与构建、`miniprogram-reader/**`→小程序语法检查；另有 `repo-hygiene` 仓库卫生检查与 `commit-lint` 提交信息校验两个通用 job）；
3. 不要提交 `backend/uploads/`、`spider/data/`、`*.pyc` 等运行时/生成数据（卫生检查会拒绝）；
4. 合并方式用 **Rebase and merge** 或 **Create a merge commit**，不要用 Squash Merge：变更日志由 git-cliff 按提交生成，压成一个提交会丢失逐条记录。仅当 PR 内提交信息不规范时才用 Squash，并把 PR 标题写成规范的 commit 信息。

## 代码规范检查（魔数与文件长度）

项目通过工具强制两类代码规范，规则口径前后端对齐：

| 端 | 工具 | 配置 | 触发时机 |
|---|---|---|---|
| backend | Maven Checkstyle | `backend/checkstyle.xml`（规则）+ `checkstyle-suppressions.xml`（存量豁免） | `mvn verify`（validate 阶段）；只做检查可用 `mvn checkstyle:check` |
| frontend | ESLint 9 flat config | `frontend/eslint.config.js`（规则与存量豁免在同一文件） | `pnpm lint`；CI 以 `--max-warnings=<上限>` 锁定基线，上限见 `.github/workflows/ci.yml` |

### 规则

1. **文件长度**：后端 Java 单文件 ≤600 行；前端 `.js`/`.vue`（SFC 三段一体）≤800 行（按去注释、去空行后的有效行数计）。
2. **方法长度**：后端单方法 ≤100 行（不含空行与注释）。
3. **魔数**：逻辑代码中不得直接写业务语义的数字字面量，必须提取为 `static final` 常量（后端）/ `const` 具名常量（前端）或移入配置。豁免：哨兵值 `-1/0/1/2`、HTTP 状态码（本项目 `BusinessException(code, msg)` 抛出，语义由全局异常处理器统一解释）、字段声明处、数组下标、prop 默认值；豁免的数值以两份配置文件为准。前端模板/样式中的布局尺寸数字不受约束。

### 检查范围

只检查以上两类。换行、自闭合、属性顺序等书写格式不纳入检查：后端没有启用任何风格规则，前端关闭了 ESLint Vue 预设带进的格式类规则，不要为此类问题单独提交格式化改动。前端另保留少量正确性规则作为兜底（`no-undef`、`eqeqeq`、`vue/no-v-html` 等）。

### 存量豁免与收敛

存量超标代码不要求一次性整改，按「改到哪里收到哪里」收敛：

- **后端**：豁免清单在 `checkstyle-suppressions.xml`，按「检查项 × 文件」逐条列出。重构触达豁免文件时，把该文件内可整改的部分收掉并**移除对应条目**；
- **前端**：豁免清单在 `eslint.config.js` 的两个存量基线块（文件超长、魔数），清单内的文件这两条规则降为 warn，清单外为 error。CI 用 `--max-warnings` 锁定告警总数，上限等于当前告警数——**新增告警会直接挂 CI**，修复存量告警后应同步调小该数字；
- 豁免条目数与告警数不写进文档，以配置文件和 CI 配置为准；改动到清单里的文件时，已不再超标的直接移出清单；
- 新增文件（不在任何豁免清单中）从第一天起受全部规则约束。

### 例外

- 数值语义由注释/常量名承载、且仅出现一次的布局调参（前端动画时长、缓动系数等）进入基线清单逐步收敛，新文件不得再写；
- `BusinessException`/HTTP 状态码是协议约定值，不算魔数；文件头魔数校验（`FileController`）中的字节签名是安全需求，已在常量中定义。

## AI 辅助开发

使用 AI 编码助手开发时，除遵守以上规范外：

1. **提交与推送由人决定**：助手不得自行执行 `git commit`、`git push`（含打 tag、发版），维护者明确同意后才可以；
2. 提交信息的 scope 按实际改动的文件选择，不凭印象填写；
3. body 的「验证」只写实际执行过的命令和结果；
4. AI 参与的提交不署名（见「不署名」）；
5. 改完代码跑一遍对应端的规范检查（前端 `pnpm lint`，后端 `mvn verify`），结果写进提交说明的「验证」。

## 后端包结构与模块依赖规则（Package-by-Feature）

后端按业务模块分包（2026-12 重构），每个模块内按 controller/service/mapper/entity/dto 分层：

| 模块 | 职责 |
|---|---|
| `user` | 登录/JWT/微信登录/账号资料 |
| `book` | 图书、分类、公告、文件素材 |
| `borrow` | 借阅状态机、罚款、取书码 |
| `booklist` | 读者书单、阅读线、AI 书单草稿与已保存书单编辑 |
| `recommend` | 推荐引擎、图书向量（BookEmbeddingService 归此） |
| `notify` | 站内信、邮件、调度推送 |
| `ops` | 统计看板、系统设置、数据初始化 |
| `ai` | LLM/ASR/RAG/工具调用，内部按域组织（analytics/booklist/booksearch/chat/confirm/tools/model/rag/prompt） |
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
`AiBranchService`（分支）、`AiTurnStateService`（授权续跑轮次状态）、
`BookListAiService`（AI 书单生成与调整）、`AdminAnalyticsService` / `AnalyticsQueryGuard`（受控 Text-to-SQL 与 SQL 守卫）、
`support/ModelOutputSanitizer`（输出消毒）。
`AiService` 仅为门面 + chat() 编排主体，新功能不要往里加——会话/授权/追问/分支各有其位。

## 后端日志

类的 Logger 一律用 Lombok 的 `@Slf4j` 声明，不手写 `LoggerFactory.getLogger(...)`，也不用 `System.out` / `printStackTrace`。

- **为什么**：两种写法生成的字段相同，都是 `private static final org.slf4j.Logger log`，日志器名都是所在类名，`logging.level` 按包配置的方式不受影响。2026-12 之前没有约定，两种写法并存，已全部统一为注解——Lombok 本就是项目依赖，注解比手写少样板代码。
- **例外**：`@Slf4j` 生成的是 `private` 字段，子类访问不到。只有需要被子类共用的 Logger 才手写 `protected static final Logger log = LoggerFactory.getLogger(当前类.class);`，并在注释里写明原因。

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
3. 提交 `chore(release): 发版 vX.Y.Z，同步三处版本号` 并打 tag（新 tag 一律用附注 tag，历史上的轻量 tag 不改动），
   然后**分开推送，一次只推一个 tag**：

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
