// 提交规范的唯一事实来源：type / scope 枚举、路径 → scope 映射、校验规则与阈值。
// commit-msg.mjs、infer-scope.mjs 与 CI（PR 标题校验、push 扫描）都从这里取，调整规则只改这一处。
// 条文说明见 CONTRIBUTING.md「提交信息规范」。
//
// 命令行:
//   node .githooks/convention.mjs title "<标题>"           校验单条首行，不合规时退出码 1
//   node .githooks/convention.mjs range <before> <after>    扫描一段提交，只告警不拦截
// 在代码中:
//   import { validateMessage, inferScopes } from './convention.mjs'
import { execSync } from 'node:child_process'

export const TYPES = ['feat', 'fix', 'perf', 'refactor', 'docs', 'test', 'build', 'ci', 'chore', 'revert']

// 改动代码的 type 必须带 scope；docs / ci / chore / revert 可省略
export const SCOPED_TYPES = new Set(['feat', 'fix', 'perf', 'refactor', 'test', 'build'])

// release 只用于发版提交: chore(release): 发版 vX.Y.Z，同步三处版本号
export const SCOPES = ['backend', 'frontend', 'miniprogram', 'db', 'ai', 'rag', 'spider', 'docs', 'ci', 'release']

// 出现即优先于其他端的 scope：迁移优先于普通后端改动，发版提交同时改三处文件
const PRECEDENCE = new Set(['db', 'rag', 'ai', 'release'])

// 计数相同时的先后，数值小者优先
const RANK = { release: 0, db: 1, rag: 2, ai: 3, ci: 4, docs: 5, backend: 6, frontend: 7, miniprogram: 8, spider: 9 }

// 路径 → scope 映射（顺序即优先级，先匹配者胜）。未命中的路径（.gitignore、LICENSE 等）不推断。
// db 与 ai/rag 必须排在 backend 之前：CONTRIBUTING 约定「db（Flyway 迁移）优先于 backend」、
// 「AI/RAG 后端改动用 ai/rag」（ai/rag 子包优先于其余 ai 子包）。
export const PATH_SCOPES = [
  [/^\.github\//, 'ci'],
  [/^\.githooks\//, 'ci'],
  [/^backend\/src\/main\/resources\/db\//, 'db'],
  [/^backend\/src\/(main|test)\/java\/com\/library\/ai\/rag\//, 'rag'],
  [/^backend\/src\/main\/resources\/mapper\/Rag[A-Za-z]*Mapper\.xml$/, 'rag'],
  [/^backend\/src\/(main|test)\/java\/com\/library\/ai\//, 'ai'],
  [/^backend\/src\/main\/resources\/mapper\/Ai[A-Za-z]*Mapper\.xml$/, 'ai'],
  [/^backend\/src\/main\/resources\/prompts\//, 'ai'],
  [/^backend\//, 'backend'],
  [/^frontend\//, 'frontend'],
  [/^miniprogram-reader\//, 'miniprogram'],
  [/^(spider|rag-docs)\//, 'spider'],
  [/^VERSION$/, 'release'],
  [/^(docs|.*\.md)$/, 'docs'],
]

export const LIMITS = { subject: 50, headerWidth: 72 }

// AI 署名脚注：约定 AI 参与的提交不署名，工具自动追加的须在提交前删除。
// 名单外的 Co-authored-by（人与人协作）不受影响。
const AI_ATTRIBUTION = [
  /(?:^|\n)[ \t>*🤖]*generated[- ](?:with|by)\b/i,
  /^assisted-by\s*[:：]/im,
  /^co-?authored-by\s*[:：][^\n]*\b(?:claude|anthropic|copilot|codex|openai|chatgpt|gpt|gemini|deepseek|cursor|zcode|glm|trae|workbuddy|devin|qwen|kimi|bot)\b/im,
]

const HEADER_RE = new RegExp(`^(${TYPES.join('|')})(\\((${SCOPES.join('|')})\\))?(!)?: (.+)$`)
const KNOWN_TYPE_RE = new RegExp(`^(${TYPES.join('|')})(\\(([^)]*)\\))?(!)?: (.+)$`)

// 显示宽度：汉字、全角符号、emoji 算 2 列，零宽字符不占列
export function displayWidth(s) {
  let w = 0
  for (const ch of s) {
    if (/[\u200b-\u200f\u202a-\u202e\ufe00-\ufe0f]/.test(ch)) continue
    const wide = /[\u1100-\u115f\u2e80-\ua4cf\uac00-\ud7a3\uf900-\ufaff\ufe30-\ufe4f\uff00-\uff60\uffe0-\uffe6]/.test(ch)
    w += wide || ch.codePointAt(0) >= 0x1f000 ? 2 : 1
  }
  return w
}

// 按暂存文件统计各 scope 的文件数（Map，键的顺序即首次出现的顺序）
export function inferScopes(files) {
  const counts = new Map()
  for (const f of files) {
    const hit = PATH_SCOPES.find(([re]) => re.test(f.replace(/\\/g, '/')))
    if (hit) counts.set(hit[1], (counts.get(hit[1]) || 0) + 1)
  }
  return counts
}

// 主要变更端：文件数最多者，计数相同时按 RANK
export function mainScope(counts) {
  return [...counts].sort((a, b) => b[1] - a[1] || RANK[a[0]] - RANK[b[0]])[0]?.[0]
}

// 校验一条提交信息。files 为暂存文件列表，给出时比对 scope；headerOnly 为真时只看首行（PR 标题）。
// 返回 { errors, warnings }：errors 非空应拒绝提交，warnings 只提示。
export function validateMessage(message, { files = [], headerOnly = false } = {}) {
  const errors = []
  const warnings = []
  // 编辑器草稿里 # 开头的注释行提交时会被 git 丢弃，校验前先剔除；其后首个非空行才是首行
  const lines = message.replace(/^\uFEFF/, '').replace(/\r\n?/g, '\n').split('\n').filter((l) => !l.startsWith('#'))
  const first = lines.findIndex((l) => l.trim())
  if (first < 0) return { errors: ['✗ 提交信息为空'], warnings }
  const header = lines[first].trimEnd()
  const body = headerOnly ? '' : lines.slice(first + 1).join('\n')
  const counts = inferScopes(files)

  if (/^Revert "/.test(header)) {
    const origin = header.slice(8, header.endsWith('"') ? -1 : undefined)
    const m = origin.match(HEADER_RE)
    const sha = (body.match(/This reverts commit ([0-9a-f]{7,40})/i) || [])[1]
    errors.push([
      `✗ 回滚提交请用约定式写法（Git 默认的 Revert "…" 不会进入变更日志）: ${header}`,
      '  改为:',
      `  ${m && m[2] ? `revert(${m[2]}): ${m[5]}` : `revert: ${origin}`}`,
      '',
      `  This reverts commit ${sha || '<sha>'}.`,
      '  <回滚原因>',
    ].join('\n'))
    return { errors, warnings }
  }

  const m = header.match(HEADER_RE)
  if (!m) {
    const known = header.match(KNOWN_TYPE_RE)
    errors.push(known && !SCOPES.includes(known[3])
      ? `✗ scope 不在枚举内: ${known[3]}\n  scope: ${SCOPES.join(' | ')}`
      : [
          `✗ 提交信息不符合 Conventional Commits 规范: ${header}`,
          '  格式: <type>(<scope>): <subject>',
          `  type: ${TYPES.join(' | ')}`,
          `  scope: ${SCOPES.join(' | ')}（可省略）`,
          '  注意: 冒号用英文半角，后面跟一个空格',
          '  示例: feat(miniprogram): 借阅页支持按状态筛选',
          '  跳过校验: SKIP_COMMIT_CHECK=1 git commit ...',
        ].join('\n'))
    return { errors, warnings }
  }
  const [, type, , scope, bang, subjectRaw] = m
  const subject = subjectRaw.trim()

  if (!subject) errors.push(`✗ subject 不能为空: ${header}`)
  if (!headerOnly && subject.length !== subjectRaw.length) errors.push(`✗ subject 首尾不能有空格: ${header}`)
  const length = [...subject].length
  if (length > LIMITS.subject) errors.push(`✗ subject 过长（${length} > ${LIMITS.subject} 字符）: ${subject}`)
  if (/[.。;；!！?？]$/u.test(subject)) errors.push(`✗ subject 结尾不加标点: ${subject}`)

  if (SCOPED_TYPES.has(type) && !scope) {
    errors.push([
      `✗ 改动代码的提交必须带 scope: ${header}`,
      `  scope: ${SCOPES.join(' | ')}`,
      counts.size ? `  按改动文件推断: ${mainScope(counts)}` : '  没有暂存文件，无法推断',
    ].join('\n'))
  }

  if (scope && files.length) {
    if (!counts.has(scope)) {
      errors.push([
        '✗ scope 与实际改动不一致:',
        `  提交信息 scope: ${scope}`,
        `  暂存文件推断:   ${counts.size ? [...counts.keys()].join(', ') : '（未命中任何 scope 路径，此类提交应省略 scope）'}`,
        '  规则: 一个 commit 使用主要变更端的 scope，次要端在 body 中说明',
      ].join('\n'))
    } else {
      const main = mainScope(counts)
      if (!PRECEDENCE.has(scope) && counts.get(scope) < counts.get(main)) {
        warnings.push([
          `⚠ scope 不是主要变更端: 提交信息为 ${scope}（${counts.get(scope)} 个文件），改动最多的是 ${main}（${counts.get(main)} 个文件）`,
          '  规则: 一个 commit 使用主要变更端的 scope，次要端在 body 中说明',
        ].join('\n'))
      }
    }
  }

  const width = displayWidth(header)
  if (width > LIMITS.headerWidth) {
    warnings.push(`⚠ 首行显示宽度 ${width} 列，超过 ${LIMITS.headerWidth} 列，单行日志里会被截断: ${header}`)
  }

  if (!headerOnly) {
    const breaking = /(^|\n)BREAKING[- ]CHANGE!??:/i.test(body)
    if (bang && !breaking) {
      errors.push('✗ 使用了 "!"，但缺少 BREAKING CHANGE 脚注\n  在正文末尾空一行后写: BREAKING CHANGE: <变了什么 + 怎么迁移>')
    }
    if (!bang && breaking) {
      errors.push('✗ 有 BREAKING CHANGE 脚注，但 type/scope 后缺少 "!"\n  写法: feat(backend)!: <subject>')
    }
    if (bang && !/(^|\n)BREAKING[- ]CHANGE!??:/.test(body)) warnings.push('⚠ BREAKING CHANGE 必须大写')

    if (type === 'revert' && !/This reverts commit [0-9a-f]{7,40}/i.test(body)) {
      errors.push('✗ 回滚提交的正文须写明被回滚的提交: This reverts commit <sha>.')
    }

    const ai = AI_ATTRIBUTION.map((re) => body.match(re)).find(Boolean)
    if (ai) errors.push(`✗ AI 参与的提交不署名，请删除这行脚注后重新提交:\n  ${ai[0].trim()}\n  规则见 CONTRIBUTING「不署名」`)
  }

  return { errors, warnings }
}

// ---- 命令行入口 ----
const [cmd, ...args] = process.argv.slice(2)

if (cmd === 'title') {
  const { errors } = validateMessage(args.join(' '), { headerOnly: true })
  if (errors.length) {
    for (const e of errors) console.error(e)
    process.exit(1)
  }
  console.log('✓ 标题符合 Conventional Commits')
}

if (cmd === 'range') {
  // before 不可达（首次推送、浅克隆）时退回最近 20 个提交
  const [before, after] = args
  const format = '--format=%H%x1f%P%x1f%B%x1e'
  // 首次尝试失败时 git 的报错不外露（回退后重试）
  const git = (c) => execSync(`git log ${c} ${format}`, { encoding: 'utf8', maxBuffer: 256 * 1024 * 1024, stdio: ['ignore', 'pipe', 'pipe'] })
  let out
  try {
    out = git(`"${before}..${after}"`)
  } catch {
    out = git(`-20 "${after}"`)
  }
  for (const rec of out.split('\x1e').map((s) => s.trim()).filter(Boolean)) {
    const [hash, parents, message] = rec.split('\x1f')
    if (parents.split(' ').length > 1) continue // 合并提交不校验
    const { errors, warnings } = validateMessage(message)
    for (const issue of [...errors, ...warnings]) {
      console.log(`::warning::${hash.slice(0, 7)} ${issue.replace(/\n\s*/g, ' ')}`)
    }
  }
}
