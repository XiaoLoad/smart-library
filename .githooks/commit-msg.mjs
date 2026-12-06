// commit-msg 钩子入口：读取提交信息与暂存文件，交给 convention.mjs 校验
// 用法: node commit-msg.mjs <msg-file> [git-dir]
import { readFileSync } from 'node:fs'
import { execSync } from 'node:child_process'
import path from 'node:path'
import { validateMessage } from './convention.mjs'

const [msgFile, gitDir = '.git'] = process.argv.slice(2)
const message = readFileSync(msgFile, 'utf8')

// 暂存文件，供 scope 一致性比对。仓库根目录优先取 git 顶层目录，兼容 worktree（git-dir 不在仓库根下）
let files = []
try {
  const root = execSync('git rev-parse --show-toplevel', { encoding: 'utf8' }).trim() || path.resolve(gitDir, '..')
  files = execSync('git diff --cached --name-only', { cwd: root, encoding: 'utf8' })
    .trim().split('\n').filter(Boolean)
} catch { /* 非 git 环境则跳过 scope 比对 */ }

const { errors, warnings } = validateMessage(message, { files })
for (const w of warnings) console.warn(w)
if (errors.length) {
  for (const e of errors) console.error(e)
  process.exit(1)
}
