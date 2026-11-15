import assert from 'node:assert/strict'
import { spawnSync } from 'node:child_process'
import { copyFileSync, existsSync, mkdtempSync, mkdirSync, readFileSync, readdirSync, rmSync, statSync, writeFileSync } from 'node:fs'
import os from 'node:os'
import path from 'node:path'
import { fileURLToPath } from 'node:url'
import { after, test } from 'node:test'
import { absolutePythonFiles, routeChangedFiles } from './codex-quality-hook.mjs'

const ROOT = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..')
const NODE = process.execPath
const tempDirs = []

function fixture() {
  const dir = mkdtempSync(path.join(os.tmpdir(), 'quality hooks '))
  tempDirs.push(dir)
  mkdirSync(path.join(dir, 'scripts'), { recursive: true })
  copyFileSync(path.join(ROOT, 'scripts', 'codex-quality-hook.mjs'), path.join(dir, 'scripts', 'codex-quality-hook.mjs'))
  copyFileSync(path.join(ROOT, 'scripts', 'install-codex-hooks.mjs'), path.join(dir, 'scripts', 'install-codex-hooks.mjs'))
  const git = (...args) => {
    const result = spawnSync('git', args, { cwd: dir, encoding: 'utf8' })
    assert.equal(result.status, 0, result.stderr)
    return result.stdout
  }
  git('init', '-q')
  git('config', 'user.email', 'test@example.invalid')
  git('config', 'user.name', 'Hook Test')
  writeFileSync(path.join(dir, '.gitignore'), 'temp/\n.codex/\n')
  writeFileSync(path.join(dir, 'package.json'), '{"name":"fixture"}\n')
  git('add', '.')
  git('commit', '-qm', 'baseline')
  return { dir, git }
}

function run(script, args, cwd, input, env = {}) {
  return spawnSync(NODE, [path.join(ROOT, 'scripts', script), ...args], {
    cwd, input: input === undefined ? undefined : JSON.stringify(input), encoding: 'utf8',
    env: { ...process.env, ...env }, timeout: 15000,
  })
}

function hookInput(dir, event, extra = {}) {
  return { cwd: dir, session_id: 'test/session sensitive', turn_id: 'turn', ...extra, hook_event_name: event }
}

test('routing includes every affected module and Python arguments stay absolute from agent-runtime cwd', () => {
  const mixed = routeChangedFiles(['apps/web/src/view.vue', 'apps/miniapp/src/page.vue'])
  assert.equal(mixed.web, true)
  assert.equal(mixed.miniapp, true)
  const lock = routeChangedFiles(['package-lock.json'])
  assert.equal(lock.web, true)
  assert.equal(lock.miniapp, true)
  assert.equal(lock.rootManifest, true)
  const root = path.join(os.tmpdir(), 'fixture path with spaces')
  const pythonArgs = absolutePythonFiles(root, ['agent-runtime/src/task.py'])
  assert.equal(pythonArgs.length, 1)
  assert.equal(pythonArgs[0], path.join(root, 'agent-runtime', 'src', 'task.py'))
  assert.equal(path.isAbsolute(pythonArgs[0]), true)
})

after(() => {
  for (const dir of tempDirs) {
    const resolved = path.resolve(dir)
    assert.ok(resolved.startsWith(path.resolve(os.tmpdir()) + path.sep))
    rmSync(resolved, { recursive: true, force: true })
  }
})

test('installer is idempotent, preserves custom hooks, and uninstalls only owned hooks', () => {
  const { dir } = fixture()
  const configPath = path.join(dir, '.codex', 'hooks.json')
  mkdirSync(path.dirname(configPath), { recursive: true })
  writeFileSync(configPath, JSON.stringify({ hooks: { Stop: [{ hooks: [{ type: 'command', command: 'custom stop' }] }], SessionStart: [{ hooks: [{ type: 'command', command: 'custom' }] }] } }))
  assert.equal(run('install-codex-hooks.mjs', ['--install'], dir).status, 0)
  const first = readFileSync(configPath, 'utf8')
  assert.equal(run('install-codex-hooks.mjs', ['--install'], dir).status, 0)
  assert.equal(readFileSync(configPath, 'utf8'), first)
  const config = JSON.parse(first)
  const ownedGroup = config.hooks.Stop.find((group) => group.hooks.some((hook) => hook.command?.includes('codex-quality-hook.mjs')))
  const ownedHandler = ownedGroup.hooks.find((hook) => hook.type === 'command')
  const invocation = spawnSync(ownedHandler.command, { cwd: dir, input: JSON.stringify(hookInput(dir, 'Stop')), encoding: 'utf8', shell: true, timeout: 15000 })
  assert.equal(invocation.status, 0, invocation.stderr)
  assert.deepEqual(JSON.parse(invocation.stdout), {})
  ownedGroup.hooks.push({ type: 'command', command: 'custom mixed handler' })
  writeFileSync(configPath, JSON.stringify(config))
  assert.equal(run('install-codex-hooks.mjs', ['--install'], dir).status, 0)
  const updated = JSON.parse(readFileSync(configPath, 'utf8'))
  assert.ok(updated.hooks.Stop.some((group) => group.hooks.some((hook) => hook.command === 'custom mixed handler')))
  assert.equal(updated.hooks.Stop.flatMap((group) => group.hooks).filter((hook) => hook.command?.includes('codex-quality-hook.mjs')).length, 1)
  assert.ok(config.hooks.Stop.some((group) => group.hooks.some((hook) => hook.command === 'custom stop')))
  assert.ok(config.hooks.SessionStart.some((group) => group.hooks.some((hook) => hook.command === 'custom')))
  assert.equal(run('install-codex-hooks.mjs', ['--uninstall'], dir).status, 0)
  const after = JSON.parse(readFileSync(configPath, 'utf8'))
  assert.ok(after.hooks.Stop.some((group) => group.hooks.some((hook) => hook.command === 'custom stop')))
  assert.ok(after.hooks.Stop.some((group) => group.hooks.some((hook) => hook.command === 'custom mixed handler')))
  assert.deepEqual(after.hooks.SessionStart, [{ hooks: [{ type: 'command', command: 'custom' }] }])
})

test('generated Windows hook command executes through PowerShell', { skip: process.platform !== 'win32' }, () => {
  const { dir } = fixture()
  const installed = run('install-codex-hooks.mjs', ['--install'], dir)
  assert.equal(installed.status, 0, installed.stderr)
  const config = JSON.parse(readFileSync(path.join(dir, '.codex', 'hooks.json'), 'utf8'))
  const handler = config.hooks.Stop.flatMap((group) => group.hooks).find((hook) => hook.command?.includes('codex-quality-hook.mjs'))
  const result = spawnSync('powershell.exe', ['-NoProfile', '-NonInteractive', '-Command', handler.commandWindows ?? handler.command], {
    cwd: dir, input: JSON.stringify(hookInput(dir, 'Stop')), encoding: 'utf8', timeout: 15000, windowsHide: true,
  })
  assert.equal(result.status, 0, result.stderr)
  assert.deepEqual(JSON.parse(result.stdout), {})
})

test('installer refuses malformed JSON shapes without changing the original bytes', () => {
  const { dir } = fixture()
  const configPath = path.join(dir, '.codex', 'hooks.json')
  mkdirSync(path.dirname(configPath), { recursive: true })
  const malformed = [
    '[{"hooks":{}}]',
    '{"hooks":[]}',
    '{"hooks":{"Stop":{"hooks":[{"type":"command","command":"custom command"}]}}}',
    '{"hooks":{"Stop":[{"hooks":{}}]}}',
    '{"hooks":{"PostToolUse":[{"hooks":["custom"]}]}}',
  ]
  for (const contents of malformed) {
    writeFileSync(configPath, contents)
    for (const action of ['--install', '--uninstall']) {
      const result = run('install-codex-hooks.mjs', [action], dir)
      assert.notEqual(result.status, 0, `${action} should reject ${contents}`)
      assert.match(result.stderr, /hooks\.json|hooks\.(?:Stop|PostToolUse)/)
      assert.equal(readFileSync(configPath, 'utf8'), contents, `${action} must leave malformed config bytes intact`)
    }
  }
})

test('linked worktree registration requires opt-in and scopes shared hooks to one root', (t) => {
  const { dir, git } = fixture()
  const linkedDir = path.join(path.dirname(dir), `${path.basename(dir)} linked worktree`)
  const added = spawnSync('git', ['worktree', 'add', '-q', '-b', 'linked-target', linkedDir], { cwd: dir, encoding: 'utf8' })
  assert.equal(added.status, 0, added.stderr)
  t.after(() => {
    spawnSync('git', ['worktree', 'remove', '--force', linkedDir], { cwd: dir, encoding: 'utf8' })
  })

  const configPath = path.join(dir, '.codex', 'hooks.json')
  mkdirSync(path.dirname(configPath), { recursive: true })
  const original = JSON.stringify({ hooks: { Stop: [{ hooks: [{ type: 'command', command: 'custom stop' }] }] } })
  writeFileSync(configPath, original)
  const installer = path.join(ROOT, 'scripts', 'install-codex-hooks.mjs')
  const install = (cwd, ...args) => spawnSync(NODE, [installer, ...args], { cwd, encoding: 'utf8', timeout: 15000 })
  const refused = install(linkedDir, '--install')
  assert.notEqual(refused.status, 0)
  assert.match(refused.stderr, /--shared-config/)
  assert.equal(readFileSync(configPath, 'utf8'), original)
  assert.equal(existsSync(path.join(linkedDir, '.codex', 'hooks.json')), false)
  assert.notEqual(install(linkedDir, '--status').status, 0)

  const sharedInstall = install(linkedDir, '--install', '--shared-config')
  assert.equal(sharedInstall.status, 0, sharedInstall.stderr)
  assert.ok(sharedInstall.stdout.includes('.codex' + path.sep + 'hooks.json'), sharedInstall.stdout)
  assert.ok(sharedInstall.stdout.includes(path.basename(dir)), sharedInstall.stdout)
  assert.ok(sharedInstall.stdout.includes(path.basename(linkedDir)), sharedInstall.stdout)
  assert.match(sharedInstall.stdout, /共享配置文件/)
  let config = JSON.parse(readFileSync(configPath, 'utf8'))
  const normalize = (value) => value.replaceAll('\\', '/')
  const quoteEnd = process.platform === 'win32' ? '"' : "'"
  const targetsWorktree = (hook, folderName) => hook.command?.includes(normalize(path.join(folderName, 'scripts', 'codex-quality-hook.mjs'))) && hook.command.endsWith(`${folderName}${quoteEnd}`)
  const linkedHandler = config.hooks.Stop.flatMap((group) => group.hooks).find((hook) => targetsWorktree(hook, path.basename(linkedDir)))
  assert.ok(linkedHandler)
  assert.ok(linkedHandler.command.includes(normalize(path.join(path.basename(linkedDir), 'scripts', 'codex-quality-hook.mjs'))))
  assert.equal(existsSync(path.join(linkedDir, '.codex', 'hooks.json')), false)

  assert.equal(install(dir, '--install').status, 0)
  config = JSON.parse(readFileSync(configPath, 'utf8'))
  const mainHandler = config.hooks.Stop.flatMap((group) => group.hooks).find((hook) => targetsWorktree(hook, path.basename(dir)))
  assert.ok(mainHandler)
  assert.ok(config.hooks.Stop.flatMap((group) => group.hooks).some((hook) => hook.command === 'custom stop'))

  const baseBranch = git('branch', '--show-current').trim()
  git('switch', '-q', '-c', 'left-conflict')
  writeFileSync(path.join(dir, 'main-broken.mjs'), 'const = broken\n')
  writeFileSync(path.join(dir, 'scope-conflict.txt'), 'left\n')
  git('add', '.')
  git('commit', '-qm', 'left conflict side')
  git('switch', '-q', baseBranch)
  git('switch', '-q', '-c', 'right-conflict')
  writeFileSync(path.join(dir, 'scope-conflict.txt'), 'right\n')
  git('add', 'scope-conflict.txt')
  git('commit', '-qm', 'right conflict side')
  git('switch', '-q', 'left-conflict')
  const conflict = spawnSync('git', ['merge', 'right-conflict'], { cwd: dir, encoding: 'utf8' })
  assert.notEqual(conflict.status, 0)
  const guarded = spawnSync(linkedHandler.command, { cwd: dir, input: JSON.stringify(hookInput(dir, 'Stop')), encoding: 'utf8', shell: true, timeout: 15000 })
  assert.equal(guarded.status, 0, guarded.stderr)
  assert.deepEqual(JSON.parse(guarded.stdout), {})
  assert.equal(existsSync(path.join(dir, 'temp', 'codex-quality-hooks')), false)
  assert.equal(existsSync(path.join(linkedDir, 'temp', 'codex-quality-hooks')), false)
  const aborted = spawnSync('git', ['merge', '--abort'], { cwd: dir, encoding: 'utf8' })
  assert.equal(aborted.status, 0, aborted.stderr)
  rmSync(path.join(dir, 'main-broken.mjs'))

  assert.equal(install(linkedDir, '--uninstall', '--shared-config').status, 0)
  config = JSON.parse(readFileSync(configPath, 'utf8'))
  assert.ok(config.hooks.Stop.flatMap((group) => group.hooks).some((hook) => hook.command === 'custom stop'))
  assert.ok(config.hooks.Stop.flatMap((group) => group.hooks).some((hook) => hook.command === mainHandler.command))
  assert.equal(config.hooks.Stop.flatMap((group) => group.hooks).some((hook) => hook.command === linkedHandler.command), false)
  assert.equal(install(dir, '--uninstall').status, 0)
  assert.deepEqual(JSON.parse(readFileSync(configPath, 'utf8')), { hooks: { Stop: [{ hooks: [{ type: 'command', command: 'custom stop' }] }] } })
})

test('PostToolUse reports syntax errors, Stop blocks, and a repaired tree passes', () => {
  const { dir, git } = fixture()
  const file = path.join(dir, 'scripts', 'broken.mjs')
  writeFileSync(file, 'const = nope\n')
  git('add', '.')
  const event = hookInput(path.join(dir, 'scripts'), 'PostToolUse', { tool_name: 'Edit', tool_input: { file_path: file } })
  const quick = run('codex-quality-hook.mjs', [], dir, event)
  assert.equal(quick.status, 0, quick.stderr)
  assert.match(JSON.parse(quick.stdout).hookSpecificOutput.additionalContext, /FAILED|SyntaxError/)
  const stopped = run('codex-quality-hook.mjs', [], dir, hookInput(path.join(dir, 'scripts'), 'Stop'))
  assert.equal(stopped.status, 0, stopped.stderr)
  assert.equal(JSON.parse(stopped.stdout).decision, 'block')
  writeFileSync(file, 'export const ok = true\n')
  const passed = run('codex-quality-hook.mjs', [], dir, hookInput(path.join(dir, 'scripts'), 'Stop'))
  assert.equal(passed.status, 0, passed.stderr)
  assert.deepEqual(JSON.parse(passed.stdout), {})
})

test('missing local ESLint is actionable and malformed Stop input cannot pass', () => {
  const { dir } = fixture()
  const webFile = path.join(dir, 'apps', 'web', 'src', 'changed.ts')
  mkdirSync(path.dirname(webFile), { recursive: true })
  writeFileSync(webFile, 'export const value = 1\n')
  const quick = run('codex-quality-hook.mjs', [], dir, hookInput(dir, 'PostToolUse'))
  assert.match(JSON.parse(quick.stdout).hookSpecificOutput.additionalContext, /ESLint 不存在/)
  const malformed = spawnSync(NODE, [path.join(ROOT, 'scripts', 'codex-quality-hook.mjs')], { cwd: dir, input: '{', encoding: 'utf8' })
  assert.equal(JSON.parse(malformed.stdout).decision, 'block')
})

test('changed paths include staged, untracked, deleted and names with spaces; docs-only skips', () => {
  const { dir, git } = fixture()
  writeFileSync(path.join(dir, 'docs-only.md'), 'notes\n')
  const docs = run('codex-quality-hook.mjs', [], dir, hookInput(dir, 'Stop'))
  assert.deepEqual(JSON.parse(docs.stdout), {})
  writeFileSync(path.join(dir, 'untracked code.mjs'), 'const =\n')
  const fail = run('codex-quality-hook.mjs', [], dir, hookInput(dir, 'Stop'))
  assert.equal(JSON.parse(fail.stdout).decision, 'block')
  git('add', 'untracked code.mjs')
  writeFileSync(path.join(dir, 'untracked code.mjs'), 'export {}\n')
  const fixed = run('codex-quality-hook.mjs', [], dir, hookInput(dir, 'Stop'))
  assert.deepEqual(JSON.parse(fixed.stdout), {})
  const cacheRoot = path.join(dir, 'temp', 'codex-quality-hooks')
  const cacheDir = path.join(cacheRoot, readdirSync(cacheRoot)[0])
  const cacheFile = path.join(cacheDir, readdirSync(cacheDir)[0])
  const cachedTime = statSync(cacheFile, { bigint: true }).mtimeNs
  const repeated = run('codex-quality-hook.mjs', [], dir, hookInput(dir, 'Stop'))
  assert.deepEqual(JSON.parse(repeated.stdout), {})
  assert.equal(statSync(cacheFile, { bigint: true }).mtimeNs, cachedTime, 'successful unchanged tree must reuse the success cache')
  writeFileSync(path.join(dir, 'untracked code.mjs'), 'const = broken again\n')
  const changedAgain = run('codex-quality-hook.mjs', [], dir, hookInput(dir, 'Stop'))
  assert.equal(JSON.parse(changedAgain.stdout).decision, 'block', 'same-path content change must invalidate cache')
  writeFileSync(path.join(dir, 'deleted.mjs'), 'export {}\n')
  git('add', '.')
  git('commit', '-qm', 'add deleted file')
  git('rm', '-q', 'deleted.mjs')
  const deleted = run('codex-quality-hook.mjs', [], dir, hookInput(dir, 'Stop'))
  assert.deepEqual(JSON.parse(deleted.stdout), {})
})

test('unresolved merge and stop continuation limit are explicit', () => {
  const { dir, git } = fixture()
  const baseBranch = git('branch', '--show-current').trim()
  git('switch', '-q', '-c', 'left')
  writeFileSync(path.join(dir, 'conflict.txt'), 'left\n')
  git('add', 'conflict.txt')
  git('commit', '-qm', 'left change')
  git('switch', '-q', baseBranch)
  git('switch', '-q', '-c', 'right')
  writeFileSync(path.join(dir, 'conflict.txt'), 'right\n')
  git('add', 'conflict.txt')
  git('commit', '-qm', 'right change')
  git('switch', '-q', 'left')
  const conflict = spawnSync('git', ['merge', 'right'], { cwd: dir, encoding: 'utf8' })
  assert.notEqual(conflict.status, 0)
  const merge = run('codex-quality-hook.mjs', [], dir, hookInput(dir, 'Stop'))
  assert.equal(JSON.parse(merge.stdout).decision, 'block')
  git('merge', '--abort')
  writeFileSync(path.join(dir, 'bad.mjs'), 'const =\n')
  const active = run('codex-quality-hook.mjs', [], dir, hookInput(dir, 'Stop', { stop_hook_active: true }))
  const result = JSON.parse(active.stdout)
  assert.equal(result.decision, undefined)
  assert.match(result.systemMessage, /UNVERIFIED|FAILED/)
})
