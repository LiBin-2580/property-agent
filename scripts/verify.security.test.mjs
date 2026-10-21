import assert from 'node:assert/strict'
import { mkdtempSync, mkdirSync, readFileSync, realpathSync, readdirSync, rmSync, writeFileSync } from 'node:fs'
import os from 'node:os'
import path from 'node:path'
import test from 'node:test'
import { execute, normalizeOsvStatus, verifySecurity } from './verify.mjs'

const fixturePrefix = 'property-agent-security-gate-'

function findLockFiles(directory, current = directory) {
  const found = []
  for (const entry of readdirSync(current, { withFileTypes: true })) {
    const entryPath = path.join(current, entry.name)
    if (entry.isDirectory()) {
      found.push(...findLockFiles(directory, entryPath))
    } else if (['package-lock.json', 'pom.xml', 'uv.lock'].includes(entry.name)) {
      found.push(path.relative(directory, entryPath).replaceAll(path.sep, '/'))
    }
  }
  return found
}

function removeFixtureRoot(root) {
  const tempRoot = realpathSync(os.tmpdir())
  const resolvedRoot = realpathSync(root)
  const relative = path.relative(tempRoot, resolvedRoot)
  const contained = relative !== '' && relative !== '..' && !relative.startsWith(`..${path.sep}`) && !path.isAbsolute(relative)
  assert.equal(contained, true)
  assert.equal(path.dirname(relative), '.')
  assert.equal(path.basename(relative).startsWith(fixturePrefix), true)
  rmSync(resolvedRoot, { recursive: true, force: true })
}

test('security gate recursively scans nested manifests and fails before claiming success', () => {
  const root = mkdtempSync(path.join(os.tmpdir(), fixturePrefix))
  const logs = []
  const errors = []
  const calls = []

  try {
    mkdirSync(path.join(root, 'agent-runtime'), { recursive: true })
    mkdirSync(path.join(root, 'apps', 'server'), { recursive: true })
    writeFileSync(path.join(root, 'package-lock.json'), '{}')
    writeFileSync(path.join(root, 'agent-runtime', 'uv.lock'), 'version = 1\n')
    writeFileSync(path.join(root, 'apps', 'server', 'pom.xml'), '<project/>\n')

    const status = verifySecurity({
      root,
      toolAvailable: () => true,
      log: (message) => logs.push(message),
      error: (message) => errors.push(message),
      runCommand: (step, command, args, cwd, _environment, captureOutput) => {
        calls.push({ step: step.name, command, args, cwd, captureOutput })
        if (step.name === '依赖漏洞扫描（osv-scanner）') {
          const manifests = findLockFiles(cwd)
          const recursive = args.includes('--recursive')
          const nestedManifestsFound = manifests.some((file) => file.includes('/'))
          return recursive && nestedManifestsFound ? 1 : 0
        }
        return 0
      },
    })

    assert.equal(status, 1)
    assert.deepEqual(calls.map(({ step }) => step), ['依赖漏洞扫描（osv-scanner）'])
    assert.equal(calls[0].cwd, root)
    assert.equal(calls[0].args.includes('--recursive'), true)
    assert.equal(calls[0].captureOutput, true)
    assert.deepEqual(calls[0].args.slice(0, 5), ['scan', '--recursive', '--data-source', 'native', '--config'])
    assert.equal(errors.length, 0)
    assert.equal(logs.some((message) => message.includes('无未接受依赖漏洞，密钥扫描通过')), false)
  } finally {
    removeFixtureRoot(root)
  }
})

test('successful scans invoke both tools and declare only the accepted-vulnerability result', () => {
  const calls = []
  const logs = []
  const errors = []
  const status = verifySecurity({
    toolAvailable: () => true,
    runCommand: (step) => {
      calls.push(step.name)
      return 0
    },
    log: (message) => logs.push(message),
    error: (message) => errors.push(message),
  })

  assert.equal(status, 0)
  assert.equal(calls.length, 2)
  assert.equal(calls[0], '依赖漏洞扫描（osv-scanner）')
  assert.equal(calls[1], '密钥扫描（gitleaks）')
  assert.equal(logs.some((message) => message.includes('无未接受依赖漏洞，密钥扫描通过')), true)
  assert.deepEqual(errors, [])
})

test('gitleaks failure is nonzero and suppresses the success declaration', () => {
  const calls = []
  const logs = []
  const status = verifySecurity({
    toolAvailable: () => true,
    runCommand: (step) => {
      calls.push(step.name)
      return step.name === '密钥扫描（gitleaks）' ? 2 : 0
    },
    log: (message) => logs.push(message),
  })

  assert.equal(status, 2)
  assert.deepEqual(calls, ['依赖漏洞扫描（osv-scanner）', '密钥扫描（gitleaks）'])
  assert.equal(logs.some((message) => message.includes('无未接受依赖漏洞，密钥扫描通过')), false)
})

test('missing tools fail before either scan is invoked', () => {
  const calls = []
  const errors = []
  const status = verifySecurity({
    toolAvailable: () => false,
    runCommand: (...args) => {
      calls.push(args)
      return 0
    },
    error: (message) => errors.push(message),
  })

  assert.equal(status, 1)
  assert.deepEqual(calls, [])
  assert.equal(errors.length, 1)
  assert.match(errors[0], /osv-scanner/)
  assert.match(errors[0], /gitleaks/)
})

test('zero-exit OSV extraction errors fail closed while ordinary warnings remain accepted', () => {
  const extractionError = 'Error during extraction: failed resolution for apps/server/pom.xml: failed resolving Maven dependencies'
  assert.equal(normalizeOsvStatus(0, extractionError), 1)
  assert.equal(normalizeOsvStatus(0, 'Warning: enricher transitivedependency/pomxml may be risky'), 0)
  assert.equal(normalizeOsvStatus(1, 'Total 0 vulnerabilities'), 1)

  const calls = []
  const logs = []
  const status = verifySecurity({
    toolAvailable: () => true,
    runCommand: (step) => {
      calls.push(step.name)
      return step.name === '依赖漏洞扫描（osv-scanner）' ? normalizeOsvStatus(0, extractionError) : 0
    },
    log: (message) => logs.push(message),
  })

  assert.equal(status, 1)
  assert.deepEqual(calls, ['依赖漏洞扫描（osv-scanner）'])
  assert.equal(logs.some((message) => message.includes('无未接受依赖漏洞，密钥扫描通过')), false)
})

test('real OSV output capture blocks a zero-exit child with an extraction error', () => {
  const root = mkdtempSync(path.join(os.tmpdir(), fixturePrefix))
  try {
    writeFileSync(path.join(root, 'scanner-fixture.mjs'),
      'import { writeFileSync } from "node:fs"\n'
      + 'process.on("exit", code => writeFileSync("scanner-exit.txt", String(code)))\n'
      + 'process.stderr.write("Error during extraction: synthetic nested manifest failure\\n")\n')
    const status = execute(
      { name: 'OSV output capture integration' },
      process.platform === 'win32' ? 'node.exe' : 'node',
      ['scanner-fixture.mjs'], root, {}, true,
    )
    assert.equal(readFileSync(path.join(root, 'scanner-exit.txt'), 'utf8'), '0')
    assert.equal(status, 1)
  } finally {
    removeFixtureRoot(root)
  }
})
