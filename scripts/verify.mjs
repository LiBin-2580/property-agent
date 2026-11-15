#!/usr/bin/env node
// 统一验证命令入口（P002-M1-5）：跨平台单一入口，README、CI、System Design 共同引用。
// 用法：
//   npm run verify            日常检查（静态检查与构建 -> 单元测试 -> 契约，Quality Spec §5/§18）
//   npm run verify:security   依赖漏洞（osv-scanner）+ 密钥扫描（gitleaks）
// 任一检查失败立即退出非零（fail-fast），不做软降级。

import { spawnSync } from 'node:child_process'
import { existsSync } from 'node:fs'
import path from 'node:path'
import { fileURLToPath } from 'node:url'

const ROOT = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..')
const isWindows = process.platform === 'win32'

const mvnw = isWindows ? 'mvnw.cmd' : './mvnw'
const npmCmd = isWindows ? 'npm.cmd' : 'npm'
const osvScanner = isWindows ? 'osv-scanner.exe' : 'osv-scanner'
const gitleaks = isWindows ? 'gitleaks.exe' : 'gitleaks'

export function execute(step, cmd, args, cwd = ROOT, extraEnv = {}, captureOutput = false) {
  const label = `[${step.name}] ${cmd} ${args.join(' ')}`
  console.log(`\n>>> ${label}`)
  // Windows 上 .cmd/.bat 包装器（npm.cmd/mvnw.cmd）必须经 shell 执行；参数均为简单 token，无引号风险
  const res = spawnSync(cmd, args, {
    cwd,
    stdio: captureOutput ? ['inherit', 'pipe', 'pipe'] : 'inherit',
    shell: isWindows,
    encoding: captureOutput ? 'utf8' : undefined,
    maxBuffer: captureOutput ? 16 * 1024 * 1024 : undefined,
    env: { ...process.env, ...extraEnv },
  })
  if (captureOutput) {
    if (res.stdout) process.stdout.write(res.stdout)
    if (res.stderr) process.stderr.write(res.stderr)
  }
  if (res.error) {
    console.error(`\n[FAILED] ${label}（${res.error.message}）`)
    return 1
  }
  const status = captureOutput ? normalizeOsvStatus(res.status, `${res.stdout ?? ''}\n${res.stderr ?? ''}`) : res.status
  if (status !== 0) {
    console.error(`\n[FAILED] ${label}（退出码 ${status}）`)
    return status ?? 1
  }
  return 0
}

export function normalizeOsvStatus(exitStatus, output = '') {
  if (exitStatus !== 0) return exitStatus ?? 1

  // osv-scanner 2.5.0 may emit an extraction/resolution error but still exit zero
  // after falling back to direct Maven dependencies. Keep ordinary warnings non-fatal.
  const extractionFailed = /(?:error during extraction:|failed resolution for\b|failed resolving\b)/i.test(output)
  return extractionFailed ? 1 : 0
}

function run(step, cmd, args, cwd = ROOT, extraEnv = {}) {
  const status = execute(step, cmd, args, cwd, extraEnv)
  if (status !== 0) process.exit(status)
}

function hasTool(tool) {
  const res = spawnSync(tool, ['--version'], { stdio: 'ignore', shell: false })
  return res.status === 0
}

function verifyDaily() {
  run({ name: 'Codex 质量钩子回归测试' }, 'node', ['--test', 'scripts/codex-quality-hook.test.mjs'])
  run({ name: '构建兼容回归（本地图片/HTTP）' }, npmCmd, ['run', 'test:build-compat'])
  // 前端：静态检查与构建 -> 单元测试（Quality Spec §5.1、§18）
  run({ name: '前端类型检查（vue-tsc）' }, npmCmd, ['run', 'typecheck:web'])
  run({ name: '前端 Lint（ESLint）' }, npmCmd, ['run', 'lint:web'])
  run({ name: '前端构建（vite build）' }, npmCmd, ['run', 'build:web'])
  run({ name: '前端单元测试（vitest）' }, npmCmd, ['run', 'test:web'])

  // P012 小程序：严格类型、请求适配单元测试和微信小程序构建。
  run({ name: '小程序类型检查（vue-tsc）' }, npmCmd, ['run', 'typecheck:miniapp'])
  run({ name: '小程序单元测试（vitest）' }, npmCmd, ['run', 'test:miniapp'])
  run({ name: '小程序构建（uni-app mp-weixin）' }, npmCmd, ['run', 'build:miniapp'])

  // 契约：OpenAPI 规范校验（TEST-CON-001）与生成 Client 一致性（TEST-CON-002）
  // Redocly 的版本检查在部分 Windows/Node 组合退出时触发 libuv async handle
  // 断言；CI=1 仅关闭联网版本检查，不改变 OpenAPI lint 规则或结果。
  run({ name: 'OpenAPI 3.1 校验（TEST-CON-001）' }, npmCmd, ['run', 'check:openapi'], ROOT, { CI: '1' })
  run({ name: '生成 Client 一致性（TEST-CON-002）' }, npmCmd, ['run', 'check:client'])

  // Java：编译、JUnit、Modulith 结构验证、Testcontainers 集成与 Migration（TEST-MIG-001/004）
  const serverDir = path.join(ROOT, 'apps', 'server')
  run({ name: 'Java 构建与测试（mvnw verify）' }, mvnw, ['verify'], serverDir)

  // Python：静态检查与单元测试
  const runtimeDir = path.join(ROOT, 'agent-runtime')
  run({ name: 'Python Lint（ruff）' }, 'uv', ['run', 'ruff', 'check', '.'], runtimeDir)
  run({ name: 'Python 类型检查（mypy）' }, 'uv', ['run', 'mypy', 'src'], runtimeDir)
  run({ name: 'Python 测试（pytest）' }, 'uv', ['run', 'pytest'], runtimeDir)

  console.log('\n========================================')
  console.log('ALL CHECKS PASSED（全部检查通过）')
  console.log('========================================')
}

export function verifySecurity({
  runCommand = execute,
  toolAvailable = hasTool,
  root = ROOT,
  log = console.log,
  error = console.error,
} = {}) {
  const missing = []
  if (!toolAvailable(osvScanner)) missing.push(`osv-scanner（https://github.com/google/osv-scanner/releases，锁定 v2.5.0）`)
  if (!toolAvailable(gitleaks)) missing.push(`gitleaks（https://github.com/gitleaks/gitleaks/releases，锁定 v8.30.1）`)
  if (missing.length > 0) {
    error(`[FAILED] 缺少扫描工具：\n  - ${missing.join('\n  - ')}\n请按锁定版本安装后重试。`)
    return 1
  }

  // 依赖漏洞扫描：根 package-lock.json、apps/server/pom.xml、agent-runtime/uv.lock（v2.4+ 发现漏洞默认退出码 1）
  // Exact, expiring DCloud build-tool exceptions are reviewed in osv-scanner.toml.
  // The scan remains blocking for every new package/version/advisory.
  const osvStatus = runCommand(
    { name: '依赖漏洞扫描（osv-scanner）' },
    osvScanner,
    ['scan', '--recursive', '--data-source', 'native', '--config', 'osv-scanner.toml', '.'],
    root,
    {},
    true,
  )
  if (osvStatus !== 0) return osvStatus

  // 密钥扫描：当前 Git 仓库全部提交与工作区（占位值/测试假密钥白名单见 .gitleaks.toml）
  // verbose 输出规则、文件和提交定位；redact 仍对命中内容执行 100% 脱敏，便于 CI 失败后安全修复。
  const gitleaksStatus = runCommand(
    { name: '密钥扫描（gitleaks）' },
    gitleaks,
    ['detect', '--source', '.', '--config', '.gitleaks.toml', '--redact', '--no-banner', '--verbose'],
    root,
  )
  if (gitleaksStatus !== 0) return gitleaksStatus

  log('\n========================================')
  log('SECURITY CHECKS PASSED（无未接受依赖漏洞，密钥扫描通过）')
  log('========================================')
  return 0
}

const args = process.argv.slice(2)
const isMain = process.argv[1] && path.resolve(process.argv[1]) === fileURLToPath(import.meta.url)
if (isMain && args.includes('--security')) {
  const status = verifySecurity()
  if (status !== 0) process.exit(status)
} else if (isMain && (args.includes('--help') || args.includes('-h'))) {
  console.log(`统一验证命令（跨平台单一入口，System Design §17）
  用法：npm run verify [--security]
  默认：静态检查与构建 + 单元测试 + 契约（vue-tsc / ESLint / vite / vitest / redocly / openapi-ts / mvnw verify / ruff / mypy / pytest）
  --security：依赖漏洞扫描（osv-scanner）+ 密钥扫描（gitleaks）`)
} else if (isMain) {
  verifyDaily()
}
