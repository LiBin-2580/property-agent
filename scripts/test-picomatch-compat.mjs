import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { createRequire } from 'node:module'
import test from 'node:test'

const require = createRequire(import.meta.url)
const viteRequire = createRequire(require.resolve('vite/package.json'))

for (const [line, picomatch] of [['2.x', require('picomatch')], ['4.x', viteRequire('picomatch')]]) {
  test(`picomatch ${line} literalizes a single repeated branch containing a star`, () => {
    for (const options of [{}, { maxExtglobRecursion: false }]) {
      assert.ok(picomatch.makeRe('assets/+(draft*)/*.svg', options).source.includes(String.raw`\+\(draft\*\)`))
      assert.ok(picomatch.makeRe('assets/*(draft*)/*.svg', options).source.includes(String.raw`\*\(draft\*\)`))
    }
  })

  test(`picomatch ${line} preserves ordinary glob, alternation and literal repetition`, () => {
    assert.equal(picomatch.isMatch('assets/icons/logo.svg', 'assets/**/logo.svg'), true)
    assert.equal(picomatch.isMatch('assets/icons/logo.svg', 'assets/@(icons|logos)/*.svg'), true)
    assert.equal(picomatch.isMatch('assets/icons/logo.png', 'assets/@(icons|logos)/*.svg'), false)
    assert.equal(picomatch.isMatch('assets/draftdraft/logo.svg', 'assets/+(draft)/*.svg'), true)
    assert.equal(picomatch.isMatch('assets/**/logo.svg', String.raw`assets/+(\*)/logo.svg`), true)
    assert.equal(picomatch.isMatch('assets/**/logo.svg', 'assets/+([*])/logo.svg'), true)
  })
}

test('the lockfile and install only resolve the two patched picomatch archives', () => {
  const lock = JSON.parse(readFileSync(new URL('../package-lock.json', import.meta.url), 'utf8'))
  const versions = new Map([
    ['2.3.2+propertyagent.1', '2.3.2'],
    ['4.0.7+propertyagent.1', '4.0.7'],
  ])
  const installedVersions = new Set()
  for (const [path, entry] of Object.entries(lock.packages)) {
    if (!path.endsWith('/picomatch')) continue
    assert.ok(versions.has(entry.version), `Unpatched picomatch at ${path}`)
    assert.equal(entry.name, '@property-agent/picomatch-compat')
    assert.equal(entry.resolved, `file:vendor/picomatch-compat/property-agent-picomatch-compat-${entry.version}.tgz`)
    const installed = JSON.parse(readFileSync(new URL(`../${path}/package.json`, import.meta.url), 'utf8'))
    assert.equal(installed.name, entry.name)
    assert.equal(installed.version, entry.version)
    assert.equal(installed.propertyAgentMaintenance.upstreamName, 'picomatch')
    assert.equal(installed.propertyAgentMaintenance.upstreamVersion, versions.get(entry.version))
    assert.equal(installed.propertyAgentMaintenance.patchedAdvisory, 'GHSA-fc5q-39xc-vjpf')
    installedVersions.add(installed.version)
  }
  assert.deepEqual([...installedVersions].sort(), [...versions.keys()].sort())
})
