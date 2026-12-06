// 根据暂存文件推断主要 scope，在提交信息草稿顶部写入提示行
// 用法: node infer-scope.mjs <commit-msg-file> [git-dir]
import { readFileSync, writeFileSync } from 'node:fs'
import { execSync } from 'node:child_process'
import path from 'node:path'
import { inferScopes, mainScope } from './convention.mjs'

const [msgFile, gitDir = '.git'] = process.argv.slice(2)
const repoRoot = path.resolve(gitDir, '..')

let staged = []
try {
  staged = execSync('git diff --cached --name-only', { cwd: repoRoot, encoding: 'utf8' })
    .trim().split('\n').filter(Boolean)
} catch { process.exit(0) }
if (!staged.length) process.exit(0)

const counts = inferScopes(staged)
const main = mainScope(counts)
const others = [...counts.keys()].filter((s) => s !== main)

let hint = '# >请填写: type: subject（改动未命中任何 scope 路径，省略 scope）'
if (main) {
  hint = `# >请填写: type(${main}): subject`
  if (others.length) hint += `\n# >次要端: ${others.join(', ')}（在 body 说明）`
}

const msg = readFileSync(msgFile, 'utf8')
if (/# >请填写:/.test(msg)) process.exit(0) // 已有提示则不重复
writeFileSync(msgFile, hint + '\n' + msg)
