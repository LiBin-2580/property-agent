import { execFileSync } from 'node:child_process'
import { createHash } from 'node:crypto'
import { mkdir, mkdtemp, readFile, readdir, writeFile } from 'node:fs/promises'
import path from 'node:path'
import { fileURLToPath } from 'node:url'

const root = fileURLToPath(new URL('../', import.meta.url))
const output = path.join(root, 'vendor', 'picomatch-compat')
const scratchRoot = path.join(root, 'temp')
const lockPath = path.join(root, 'package-lock.json')
const localName = '@property-agent/picomatch-compat'
const localBasename = 'property-agent-picomatch-compat'
const archives = new Map([
  ['2.3.2', 'V7+vQEJ06Z+c5tSye8S+nHUfI51xoXIXjHQ99cQtKUkQqqO1kO/KCJUfZXuB47h/YBlDhah2H3hdUGXn8ie0oA=='],
  ['4.0.7', 'qcJu88Q2IWqJsDD529JKMdwGm/dvInW4HvQnRwiH9JtihJvzGOscDtHE3x1pBKeUOTysQ8kVmLnJ2kJu7yhcGA=='],
])

function npmPack(spec, destination) {
  const args = ['pack', spec, '--ignore-scripts', '--pack-destination', destination]
  if (process.platform === 'win32') {
    const npmCli = path.join(path.dirname(process.execPath), 'node_modules', 'npm', 'bin', 'npm-cli.js')
    execFileSync(process.execPath, [npmCli, ...args], { stdio: 'inherit' })
  } else {
    execFileSync('npm', args, { stdio: 'inherit' })
  }
}

async function snapshot(directory, relative = '') {
  const files = {}
  for (const entry of await readdir(path.join(directory, relative), { withFileTypes: true })) {
    const filename = path.posix.join(relative, entry.name)
    if (entry.isDirectory()) Object.assign(files, await snapshot(directory, filename))
    else if (entry.isFile()) {
      files[filename] = createHash('sha256').update(await readFile(path.join(directory, filename))).digest('hex')
    } else throw new Error(`Unsupported archive member: ${filename}`)
  }
  return files
}

function patchParser(source) {
  const header = 'const analyzeRepeatedExtglob = (body, options) => {\n'
  const branches = '  const branches = splitTopLevel(body).map(branch => branch.trim());\n\n'
  const unchanged = 'return { risky: false };'
  const optOut = 'if (options.maxExtglobRecursion === false) {'
  const close = '    const analysis = analyzeRepeatedExtglob(body, opts);\n\n'
    + "    if ((token.type === 'plus' || token.type === 'star') && analysis.risky) {"
  const start = source.indexOf(header)
  const end = source.indexOf('\n};', start)
  if (start < 0 || end < 0) throw new Error('Unexpected repeated-extglob parser')
  const body = source.slice(start, end)
  if (body.split(branches).length !== 2 || body.split(unchanged).length !== 3
    || body.split(optOut).length !== 2 || !body.endsWith(unchanged) || source.split(close).length !== 2) {
    throw new Error('Unexpected repeated-extglob analyzer structure')
  }
  const modified = body.slice(0, -unchanged.length)
    .replace(branches, '')
    .replace(header, 'const analyzeRepeatedExtglob = (body, options, singleBranch, hasWildcard) => {\n' + branches + [
      '  // CVE-2026-112366: do not nest unbounded wildcard repetition in a single branch.',
      '  const riskySingleBranch = hasWildcard && (singleBranch || branches.length === 1);',
      '',
      '',
    ].join('\n'))
    .replace(optOut, 'if (options.maxExtglobRecursion === false && !riskySingleBranch) {')
    + 'return { risky: riskySingleBranch };'
  return (source.slice(0, start) + modified + source.slice(end)).replace(close, [
    "    const repeated = token.type === 'plus' || token.type === 'star';",
    '    const hasWildcard = repeated && tokens.slice(token.tokensIndex + 2).some(child =>',
    "      (child.type === 'star' || child.type === 'globstar') && child.output !== ''",
    '    );',
    '    const analysis = analyzeRepeatedExtglob(body, opts, token.conditions === 1, hasWildcard);',
    '',
    '    if (repeated && analysis.risky) {',
  ].join('\n'))
}

await mkdir(scratchRoot, { recursive: true })
await mkdir(output, { recursive: true })
const lock = JSON.parse(await readFile(lockPath, 'utf8'))
const packages = Object.entries(lock.packages).filter(([name]) => name.endsWith('/picomatch'))
const refreshed = new Set()
for (const [version, integrity] of archives) {
  const scratch = await mkdtemp(path.join(scratchRoot, 'picomatch-compat-'))
  const tarball = `picomatch-${version}.tgz`
  npmPack(`https://registry.npmjs.org/picomatch/-/${tarball}`, scratch)
  const archive = path.join(scratch, tarball)
  const originalDigest = createHash('sha512').update(await readFile(archive)).digest('base64')
  if (originalDigest !== integrity) throw new Error(`Upstream integrity mismatch: ${version}`)
  execFileSync('tar', ['-xzf', archive, '-C', scratch])
  const packageDir = path.join(scratch, 'package')
  const before = await snapshot(packageDir)
  const manifestPath = path.join(packageDir, 'package.json')
  const manifest = JSON.parse(await readFile(manifestPath, 'utf8'))
  if (manifest.name !== 'picomatch' || manifest.version !== version) throw new Error('Unexpected upstream archive')
  const parsePath = path.join(packageDir, 'lib', 'parse.js')
  await writeFile(parsePath, patchParser(await readFile(parsePath, 'utf8')))
  manifest.name = localName
  manifest.version = `${version}+propertyagent.1`
  manifest.private = true
  manifest.propertyAgentMaintenance = {
    upstreamName: 'picomatch',
    upstreamVersion: version,
    upstreamIntegrity: `sha512-${integrity}`,
    patchedAdvisory: 'GHSA-fc5q-39xc-vjpf',
  }
  await writeFile(manifestPath, JSON.stringify(manifest, null, 2) + '\n')
  const after = await snapshot(packageDir)
  if (JSON.stringify(Object.keys(before).sort()) !== JSON.stringify(Object.keys(after).sort())
    || JSON.stringify(Object.keys(after).filter(name => before[name] !== after[name]).sort())
      !== JSON.stringify(['lib/parse.js', 'package.json'])) {
    throw new Error(`Unexpected patched package delta: ${version}`)
  }
  npmPack(packageDir, output)
  const unpacked = await mkdtemp(path.join(scratch, 'verify-'))
  const packed = path.join(output, `${localBasename}-${manifest.version}.tgz`)
  execFileSync('tar', ['-xzf', packed, '-C', unpacked])
  const packedFiles = await snapshot(path.join(unpacked, 'package'))
  if (JSON.stringify(Object.entries(after).sort()) !== JSON.stringify(Object.entries(packedFiles).sort())) {
    throw new Error(`Packed archive differs from the patched tree: ${version}`)
  }
  const localArchive = `file:vendor/picomatch-compat/${path.basename(packed)}`
  const localIntegrity = `sha512-${createHash('sha512').update(await readFile(packed)).digest('base64')}`
  for (const [name, entry] of packages) {
    if (entry.version !== version && entry.version !== manifest.version) continue
    entry.name = localName
    entry.version = manifest.version
    entry.resolved = localArchive
    entry.integrity = localIntegrity
    refreshed.add(name)
  }
  console.log(`Verified picomatch ${manifest.version} with ${Object.keys(after).length} files`)
}
if (packages.length === 0 || refreshed.size !== packages.length) throw new Error('Unreviewed picomatch lock entry')
await writeFile(lockPath, JSON.stringify(lock, null, 2) + '\n')
