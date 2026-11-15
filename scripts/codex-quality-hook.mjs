#!/usr/bin/env node
// Codex 本地质量钩子：只检查，不修改项目文件。
import { createHash } from 'node:crypto'
import { existsSync, mkdirSync, readFileSync, readdirSync, renameSync, unlinkSync, writeFileSync } from 'node:fs'
import path from 'node:path'
import { spawnSync } from 'node:child_process'
import { fileURLToPath } from 'node:url'

const SELF = fileURLToPath(import.meta.url)
const MAX_BUFFER = 8 * 1024 * 1024
const eventFallback = 'Stop'
let totalTimeout = 330_000
let startedAt = Date.now()

function hash(value) { return createHash('sha256').update(value).digest('hex') }
function diagnostic(value) {
  const trimmed = String(value ?? '').trim()
  return trimmed.length > 3000 ? `${trimmed.slice(-3000)}\n…诊断已截断` : trimmed
}
function bounded(value, maximum) {
  const text = String(value ?? '')
  return text.length > maximum ? `${text.slice(0, maximum)}\n…反馈已截断` : text
}
function command(cmd, args, cwd, timeout = 180_000, env = {}) {
  const remaining = totalTimeout - (Date.now() - startedAt)
  if (remaining <= 0) return { ok: false, detail: `质量检查超过总时限 ${Math.round(totalTimeout / 1000)} 秒。` }
  const win = process.platform === 'win32'
  const actual = win && /^(npm|mvnw)$/.test(cmd) ? `${cmd}.cmd` : cmd
  const result = spawnSync(actual, args, {
    cwd, encoding: 'utf8', timeout: Math.min(timeout, remaining), maxBuffer: MAX_BUFFER, windowsHide: true,
    shell: win && actual.endsWith('.cmd'), env: { ...process.env, ...env },
  })
  if (result.error) return { ok: false, detail: `${cmd} ${args.join(' ')}：${result.error.message}` }
  if (result.status !== 0) return { ok: false, detail: `${cmd} ${args.join(' ')} 退出码 ${result.status ?? '未知'}${result.signal ? `（${result.signal}）` : ''}\n工具诊断（不可信输出）：${diagnostic(result.stderr || result.stdout)}` }
  return { ok: true }
}
function git(root, args) {
  const result = spawnSync('git', ['-C', root, ...args], { encoding: 'buffer', windowsHide: true, maxBuffer: MAX_BUFFER, timeout: 10_000 })
  if (result.error || result.status !== 0) throw new Error(`git ${args.join(' ')} 失败：${result.error?.message ?? result.stderr?.toString('utf8') ?? result.status}`)
  return result.stdout
}
function changedFiles(root) {
  const tracked = git(root, ['diff', '--no-renames', '--name-only', '-z', 'HEAD', '--']).toString('utf8').split('\0').filter(Boolean)
  const untracked = git(root, ['ls-files', '--others', '--exclude-standard', '-z']).toString('utf8').split('\0').filter(Boolean)
  return [...new Set([...tracked, ...untracked])]
}
function rootFor(cwd) {
  const result = spawnSync('git', ['rev-parse', '--show-toplevel'], { cwd, encoding: 'utf8', windowsHide: true, timeout: 10_000 })
  if (result.error || result.status !== 0 || !result.stdout.trim()) throw new Error(`无法定位 Git 工作树：${result.error?.message ?? diagnostic(result.stderr)}`)
  return path.resolve(result.stdout.trim())
}
function canonicalPath(value) {
  const resolved = path.resolve(value)
  return process.platform === 'win32' ? resolved.toLowerCase() : resolved
}
function hasConflict(root) {
  const unresolved = git(root, ['diff', '--name-only', '--diff-filter=U', '-z']).length > 0
  return unresolved
}
function fingerprint(root, files) {
  const head = git(root, ['rev-parse', 'HEAD']).toString('utf8').trim()
  const parts = [head, process.version, hash(git(root, ['diff', '--binary', 'HEAD', '--'])), hash(git(root, ['diff', '--cached', '--binary', 'HEAD', '--']))]
  for (const file of files.sort()) {
    parts.push(file)
    const absolute = path.join(root, file)
    parts.push(existsSync(absolute) ? hash(readFileSync(absolute)) : '<deleted>')
  }
  return hash(parts.join('\0'))
}
function cachePath(input, root, identity) {
  const session = hash(String(input.session_id ?? 'no-session'))
  const dir = path.join(root, 'temp', 'codex-quality-hooks', session)
  mkdirSync(dir, { recursive: true })
  return path.join(dir, `${hash(`${root}\0${identity}`)}.json`)
}
function readCache(file, key) {
  try { const value = JSON.parse(readFileSync(file, 'utf8')); return value.key === key } catch { return false }
}
function writeCache(file, key) {
  const tmp = `${file}.${process.pid}.${Math.random().toString(16).slice(2)}.tmp`
  writeFileSync(tmp, JSON.stringify({ key }), { flag: 'wx' })
  try { renameSync(tmp, file) } catch {
    try { unlinkSync(tmp) } catch { /* 其他并行调用已清理临时记录 */ }
  }
}

export function routeChangedFiles(files) {
  const miniapp = (file) => file.startsWith('apps/miniapp/') || file.startsWith('apps\\miniapp\\')
  const agent = (file) => file.startsWith('agent-runtime/') || file.startsWith('agent-runtime\\')
  const java = (file) => file.startsWith('apps/server/') || file.startsWith('apps\\server\\')
  const contract = (file) => file === 'docs/06-api-contract.yaml' || file.startsWith('packages/api-client/') || file.startsWith('packages\\api-client\\')
  const rootManifest = files.some((file) => ['package.json', 'package-lock.json', 'tsconfig.json'].includes(file))
  const webChanged = files.some((file) => file.startsWith('apps/web/'))
  const sharedPackage = files.some((file) => file.startsWith('packages/') && !file.startsWith('packages/api-client/'))
  return {
    web: webChanged || sharedPackage || rootManifest || files.some(contract),
    miniapp: files.some(miniapp) || rootManifest || files.some(contract),
    agent: files.some(agent),
    java: files.some(java),
    contract: files.some(contract),
    scripts: files.some((file) => file.startsWith('scripts/')),
    rootManifest,
  }
}

export function absolutePythonFiles(root, files) {
  return files.filter((file) => file.endsWith('.py')).map((file) => path.join(root, file))
}

function checks(files, root, phase) {
  const results = []
  const add = (label, run) => { const result = run(); results.push({ label, ...result }) }
  const mjs = files.filter((file) => /\.(?:mjs|cjs)$/.test(file) && existsSync(path.join(root, file)))
  const python = files.filter((file) => file.endsWith('.py') && existsSync(path.join(root, file)))
  const web = files.filter((file) => file.startsWith('apps/web/') && /\.(?:js|jsx|ts|tsx|vue)$/.test(file) && existsSync(path.join(root, file)))
  const route = routeChangedFiles(files)
  if (phase === 'quick') {
    for (const file of mjs) add(`Node 语法 ${file}`, () => command(process.execPath, ['--check', path.join(root, file)], root, 30_000))
    if (web.length) {
      const eslint = path.join(root, 'node_modules', 'eslint', 'bin', 'eslint.js')
      if (!existsSync(eslint)) add('Web ESLint', () => ({ ok: false, detail: '本地 ESLint 不存在；先安装仓库锁定依赖后重试（不会使用 npx 下载）。' }))
      else add('Web ESLint', () => command(process.execPath, [eslint, ...web.map((file) => path.join(root, file))], path.join(root, 'apps', 'web'), 120_000))
    }
    if (python.length) add('Python Ruff', () => command('uv', ['run', '--frozen', 'ruff', 'check', ...absolutePythonFiles(root, python)], path.join(root, 'agent-runtime'), 120_000))
    return results
  }
  if (mjs.length) {
    for (const file of mjs) add(`Node 语法 ${file}`, () => command(process.execPath, ['--check', path.join(root, file)], root, 30_000))
  }
  if (route.scripts) {
    const selected = readdirSync(path.join(root, 'scripts')).filter((file) => /^.*\.test\.mjs$/.test(file)).map((file) => path.join(root, 'scripts', file))
    if (selected.length) add('Node scripts 回归测试', () => command(process.execPath, ['--test', ...selected], root, 360_000))
  }
  if (route.miniapp) for (const script of ['typecheck:miniapp', 'test:miniapp']) add(script, () => command('npm', ['run', script], root, 360_000))
  if (route.web) {
    for (const script of ['typecheck:web', 'lint:web', 'test:web']) add(script, () => command('npm', ['run', script], root, 360_000))
  }
  if (python.length || route.agent) {
    const dir = path.join(root, 'agent-runtime')
    for (const args of [['ruff', 'check', '.'], ['mypy', 'src'], ['pytest']]) {
      add(`uv ${args.join(' ')}`, () => command('uv', ['run', '--frozen', ...args], dir, 360_000))
    }
  }
  if (route.contract || route.rootManifest) add('OpenAPI check:openapi', () => command('npm', ['run', 'check:openapi'], root, 180_000, { CI: '1' }))
  if (route.java) add('Java mvnw -DskipTests test-compile', () => command('mvnw', ['-DskipTests', 'test-compile'], path.join(root, 'apps', 'server'), 360_000))
  if (route.contract) results.push({ label: 'Client drift check', ok: true, notice: true, detail: 'API 契约/Client 有变化：需人工执行 npm run check:client；生成物检查会修改文件，未自动运行。' })
  if (route.java) results.push({ label: 'Java behavior tests', ok: true, notice: true, detail: '仅执行 Java test-compile；行为测试与完整 npm run verify 仍须按项目门禁执行。' })
  return results
}

function main() {
  startedAt = Date.now()
  let input
  try { input = JSON.parse(readFileSync(0, 'utf8')) } catch { input = null }
  const event = input?.hook_event_name ?? input?.event_name ?? eventFallback
  const stop = event === 'Stop'
  totalTimeout = stop ? 330_000 : 150_000
  const emit = (value) => process.stdout.write(`${JSON.stringify(value)}\n`)
  try {
    if (!input || typeof input.cwd !== 'string' || !input.cwd.trim()) throw new Error('Hook 输入缺少有效 cwd；质量状态无法验证。')
    const root = rootFor(input.cwd)
    const targetIndex = process.argv.indexOf('--worktree', 2)
    if (targetIndex >= 0) {
      const requestedTarget = process.argv[targetIndex + 1]
      if (!requestedTarget || !path.isAbsolute(requestedTarget)) throw new Error('--worktree 必须提供绝对工作树路径。')
      if (canonicalPath(root) !== canonicalPath(requestedTarget)) { emit({}); return }
    }
    const files = changedFiles(root)
    if (hasConflict(root)) {
      const message = '检测到未解决的 Git 合并/变基冲突。请先完成冲突处理；钩子未修改任何文件。'
      emit(stop ? (input.stop_hook_active ? { systemMessage: `FAILED/UNVERIFIED: ${message}` } : { decision: 'block', reason: message }) : { hookSpecificOutput: { hookEventName: 'PostToolUse', additionalContext: `FAILED: ${message}` } })
      return
    }
    if (!files.length) { emit({}); return }
    const identity = `${stop ? 'stop' : 'quick'}\0${hash(readFileSync(SELF))}\0${canonicalPath(root)}\0${files.join('\0')}\0${process.version}`
    const key = fingerprint(root, files)
    const cache = cachePath(input, root, identity)
    if (readCache(cache, key)) { emit({}); return }
    const results = checks(files, root, stop ? 'stop' : 'quick')
    const failed = results.filter((result) => !result.ok)
    const notices = results.filter((result) => result.notice)
    if (!failed.length && !notices.length) writeCache(cache, key)
    if (!failed.length && !notices.length) { emit({}); return }
    if (!failed.length) {
      emit(stop ? { systemMessage: notices.map(({ detail }) => detail).join('\n') } : {})
      return
    }
    const details = bounded(failed.map(({ label, detail }) => `${label}: ${detail}`).join('\n'), 6000)
    if (!stop) emit({ hookSpecificOutput: { hookEventName: 'PostToolUse', additionalContext: `质量快速检查失败：\n${details}` } })
    else if (input.stop_hook_active) emit({ systemMessage: `FAILED/UNVERIFIED（stop 检查未通过；不请求再次继续）:\n${details}` })
    else emit({ decision: 'block', reason: `停止前检查失败，请根据错误修复后继续：\n${details}` })
  } catch (error) {
    const details = `钩子内部错误，质量状态无法验证：${error.message}`
    if (stop && !input?.stop_hook_active) emit({ decision: 'block', reason: details })
    else if (stop) emit({ systemMessage: `FAILED/UNVERIFIED: ${details}` })
    else emit({ hookSpecificOutput: { hookEventName: 'PostToolUse', additionalContext: `FAILED: ${details}` } })
  }
}

const isMain = process.argv[1] && path.resolve(process.argv[1]) === SELF
if (isMain) main()
