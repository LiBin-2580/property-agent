#!/usr/bin/env node
// 安装当前工作树的 Codex 质量钩子，不修改用户级配置。
import { existsSync, mkdirSync, readFileSync, writeFileSync, renameSync } from 'node:fs'
import path from 'node:path'
import { spawnSync } from 'node:child_process'

const nodePath = process.execPath
const isWindows = process.platform === 'win32'
const quote = (value) => isWindows
  ? `"${value.replaceAll('\\', '/').replaceAll('"', '\\"')}"`
  : `'${value.replaceAll("'", "'\\''")}'`
const powershellQuote = (value) => `'${value.replaceAll('\\', '/').replaceAll("'", "''")}'`
const args = process.argv.slice(2)

function fail(message) { console.error(`[codex hooks] ${message}`); process.exitCode = 1 }
function isRecord(value) { return value !== null && typeof value === 'object' && !Array.isArray(value) }
function gitRoot(cwd) {
  const result = spawnSync('git', ['rev-parse', '--show-toplevel'], { cwd, encoding: 'utf8', windowsHide: true, timeout: 10_000 })
  if (result.status !== 0 || !result.stdout.trim()) throw new Error(`当前目录不是 Git 工作树：${cwd}`)
  return path.resolve(result.stdout.trim())
}
function worktreeList(cwd) {
  const result = spawnSync('git', ['worktree', 'list', '--porcelain'], { cwd, encoding: 'utf8', windowsHide: true, timeout: 10_000 })
  if (result.status !== 0 || !result.stdout) throw new Error(`无法解析 Git worktree 列表：${result.stderr?.trim() ?? result.status}`)
  const mainLine = result.stdout.split(/\r?\n/).find((line) => line.startsWith('worktree '))
  if (!mainLine) throw new Error('当前仓库没有可用的主 worktree；暂不支持 bare 仓库。')
  return path.resolve(mainLine.slice('worktree '.length))
}
function canonicalPath(value) {
  const resolved = path.resolve(value)
  return process.platform === 'win32' ? resolved.toLowerCase() : resolved
}
const targetRoot = gitRoot(process.cwd())
const mainRoot = worktreeList(process.cwd())
const linked = canonicalPath(targetRoot) !== canonicalPath(mainRoot)
const sharedConfig = args.includes('--shared-config')
if (linked && !sharedConfig) throw new Error(`此 Codex CLI 版本读取主 worktree 的钩子配置：${path.join(mainRoot, '.codex', 'hooks.json')}。检查该目标后，使用 --shared-config 执行操作；不会回退写入 linked worktree。`)
const repo = sharedConfig ? mainRoot : targetRoot
const configPath = path.join(repo, '.codex', 'hooks.json')
const hookScript = path.join(targetRoot, 'scripts', 'codex-quality-hook.mjs')
if (!existsSync(hookScript)) throw new Error(`目标工作树缺少钩子脚本：${hookScript}`)
const ownedCommand = `${quote(nodePath)} ${quote(hookScript)} --worktree ${quote(targetRoot)}`
// Windows Hook 由 PowerShell 启动；带引号的可执行路径需要调用运算符。
const windowsCommand = `& ${powershellQuote(nodePath)} ${powershellQuote(hookScript)} --worktree ${powershellQuote(targetRoot)}`
function readConfig() {
  if (!existsSync(configPath)) return { hooks: {} }
  let config
  try { config = JSON.parse(readFileSync(configPath, 'utf8')) } catch { throw new Error(`配置不是有效 JSON：${configPath}`) }
  if (!isRecord(config)) throw new Error('hooks.json 顶层必须是 JSON 对象；文件未修改。')
  if (Object.hasOwn(config, 'hooks') && !isRecord(config.hooks)) throw new Error('hooks.json 的 hooks 必须是 JSON 对象；文件未修改。')
  config.hooks ??= {}
  for (const event of ['PostToolUse', 'Stop']) {
    if (!Object.hasOwn(config.hooks, event)) continue
    const groups = config.hooks[event]
    if (!Array.isArray(groups)) throw new Error(`hooks.${event} 必须是数组；文件未修改。`)
    groups.forEach((group, index) => {
      if (!isRecord(group) || !Array.isArray(group.hooks)) throw new Error(`hooks.${event}[${index}] 必须是包含 hooks 数组的对象；文件未修改。`)
      group.hooks.forEach((hook, hookIndex) => {
        if (!isRecord(hook)) throw new Error(`hooks.${event}[${index}].hooks[${hookIndex}] 必须是对象；文件未修改。`)
      })
    })
  }
  return config
}
function isOwned(item) {
  return item?.type === 'command' && typeof item.command === 'string' && item.command.endsWith(`${quote(hookScript)} --worktree ${quote(targetRoot)}`)
}
function removeOwned(entry) {
  if (!Array.isArray(entry?.hooks)) return entry
  const hooks = entry.hooks.filter((item) => !isOwned(item))
  return hooks.length ? { ...entry, hooks } : null
}
function writeConfig(config) {
  mkdirSync(path.dirname(configPath), { recursive: true })
  const tmp = `${configPath}.${process.pid}.tmp`
  writeFileSync(tmp, `${JSON.stringify(config, null, 2)}\n`, { flag: 'w' })
  renameSync(tmp, configPath)
}

try {
  if (args.includes('--status')) {
    if (!existsSync(configPath)) { console.log('未安装'); process.exit(0) }
    const config = readConfig()
    const entries = Object.values(config.hooks ?? {}).flat().flatMap((entry) => entry?.hooks ?? []).filter(isOwned).length
    const inline = Object.values(config.hooks ?? {}).flat().flatMap((entry) => entry?.hooks ?? []).filter((item) => item?.type !== 'command').length
    console.log(`工作树命令钩子：${entries ? '已安装' : '未安装'}；其他非命令钩子：${inline}（保留）。Codex TOML 中的内联配置不由本工具读取。${sharedConfig ? `共享配置文件：${configPath}；目标工作树：${targetRoot}` : `配置文件：${configPath}；目标工作树：${targetRoot}`}`)
    process.exit(0)
  }
  if (!args.includes('--install') && !args.includes('--uninstall')) throw new Error('用法：node scripts/install-codex-hooks.mjs --install|--uninstall|--status')
  const config = readConfig()
  for (const event of ['PostToolUse', 'Stop']) {
    const existing = Array.isArray(config.hooks[event]) ? config.hooks[event] : []
    const retained = existing.map(removeOwned).filter(Boolean)
    if (args.includes('--install')) {
      const matcher = event === 'PostToolUse' ? 'Bash|Edit|Write|apply_patch' : undefined
      retained.push({ ...(matcher ? { matcher } : {}), hooks: [{ type: 'command', command: ownedCommand, ...(isWindows ? { commandWindows: windowsCommand } : {}), timeout: event === 'Stop' ? 360 : 180 }] })
    }
    if (retained.length) config.hooks[event] = retained
    else delete config.hooks[event]
  }
  writeConfig(config)
  console.log(`${args.includes('--install') ? '已安装当前工作树钩子' : '已移除此工作树拥有的钩子'}；${sharedConfig ? `共享配置文件：${configPath}` : `配置文件：${configPath}`}；目标工作树：${targetRoot}`)
} catch (error) { fail(error.message) }
