// Rebuild explicit project-maintained variants from integrity-pinned upstream archives.
import { createHash } from 'node:crypto'
import { mkdir, mkdtemp, readFile, readdir, writeFile } from 'node:fs/promises'
import path from 'node:path'
import { spawnSync } from 'node:child_process'
import { fileURLToPath } from 'node:url'

const root = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..')
const output = path.join(root, 'vendor', 'dcloud-compat')
await mkdir(path.join(root, 'temp'), { recursive: true })
await mkdir(output, { recursive: true })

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

async function prepare(recipe) {
  const scratch = await mkdtemp(path.join(root, 'temp', 'dcloud-compat-package-'))
  const response = await fetch(recipe.tarball)
  if (!response.ok) throw new Error(`Upstream archive fetch failed: ${response.status}`)
  const archive = Buffer.from(await response.arrayBuffer())
  if (createHash('sha512').update(archive).digest('base64') !== recipe.integrity) {
    throw new Error('Upstream archive integrity mismatch')
  }
  const archivePath = path.join(scratch, 'upstream.tgz')
  await writeFile(archivePath, archive)
  const extracted = spawnSync('tar', ['-xzf', archivePath, '-C', scratch], { stdio: 'inherit' })
  if (extracted.status !== 0) throw new Error('Upstream archive extraction failed')
  const packageDir = path.join(scratch, 'package')
  const before = await snapshot(packageDir)
  const manifestPath = path.join(packageDir, 'package.json')
  const manifest = JSON.parse(await readFile(manifestPath, 'utf8'))
  if (manifest.version !== recipe.version) throw new Error('Unexpected upstream package version')
  await recipe.patch(packageDir, manifest)
  manifest.version = recipe.localVersion
  manifest.propertyAgentMaintenance = {
    upstreamVersion: recipe.version,
    upstreamIntegrity: `sha512-${recipe.integrity}`,
    scope: recipe.scope,
  }
  await writeFile(manifestPath, JSON.stringify(manifest, null, 2) + '\n')
  const after = await snapshot(packageDir)
  if (JSON.stringify(Object.keys(before).sort()) !== JSON.stringify(Object.keys(after).sort())) {
    throw new Error('Archive member list changed')
  }
  const changed = Object.keys(before).filter(filename => before[filename] !== after[filename]).sort()
  if (JSON.stringify(changed) !== JSON.stringify(recipe.allowedChanges.toSorted())) {
    throw new Error(`Unexpected package delta: ${changed.join(', ')}`)
  }
  console.log(`Verified ${Object.keys(before).length} members; changed only ${changed.join(', ')}`)
  const args = ['pack', '--pack-destination', output, '--ignore-scripts']
  const npmCli = path.join(path.dirname(process.execPath), 'node_modules', 'npm', 'bin', 'npm-cli.js')
  const packed = process.platform === 'win32'
    ? spawnSync(process.execPath, [npmCli, ...args], { cwd: packageDir, stdio: 'inherit' })
    : spawnSync('npm', args, { cwd: packageDir, stdio: 'inherit' })
  if (packed.status !== 0) throw new Error('Local compatibility package creation failed')
  const packedName = `${manifest.name.replace(/^@/, '').replaceAll('/', '-')}-${manifest.version}.tgz`
  const unpacked = path.join(scratch, 'verify-packed')
  await mkdir(unpacked)
  const verified = spawnSync('tar', ['-xzf', path.join(output, packedName), '-C', unpacked], { stdio: 'inherit' })
  if (verified.status !== 0) throw new Error('Packed archive verification extraction failed')
  const packedFiles = await snapshot(path.join(unpacked, 'package'))
  if (JSON.stringify(Object.entries(after).sort()) !== JSON.stringify(Object.entries(packedFiles).sort())) {
    throw new Error('Packed archive does not match the verified transformed tree')
  }
  console.log(`Verified packed archive: ${Object.keys(packedFiles).length} matching members`)
}

await prepare({
  version: '3.0.0-5020620260917001',
  localVersion: '3.0.0-5020620260917001.propertyagent.1',
  integrity: 'xuvFhO8nvBZwfjodOFgppgVUtVM9hZZljZspQSJDNAE7/1loGGPb7hpoRroGLZ1nGeOknwxYWwtvELmxT4gVuA==',
  tarball: 'https://registry.npmjs.org/@dcloudio/vite-plugin-uni/-/vite-plugin-uni-3.0.0-5020620260917001.tgz',
  allowedChanges: ['package.json'],
  scope: 'Project-maintained metadata compatibility variant; upstream JS unchanged',
  patch: async (_directory, manifest) => {
    if (manifest.peerDependencies.vite !== '5.2.8') throw new Error('Unexpected upstream Vite peer')
    manifest.peerDependencies.vite = '^7.3.7'
    manifest.dependencies['@vitejs/plugin-vue'] = '6.0.10'
    manifest.dependencies['@vitejs/plugin-vue-jsx'] = '5.1.6'
    manifest.dependencies['@vitejs/plugin-legacy'] = '7.2.1'
  },
})

await prepare({
  version: '0.10.3',
  localVersion: '0.10.3-propertyagent.2',
  integrity: 'Gd5IpL3U2bFIO57Fh/OA3HCpWm4uW/pU01E75rI03BXfTdz3T+J7TwvyG1XaqsQ7/DSlS99GXtLQPlfFIe28UA==',
  tarball: 'https://registry.npmjs.org/@jimp/core/-/core-0.10.3.tgz',
  allowedChanges: ['package.json', 'dist/request.js', 'es/request.js', 'dist/request.js.map', 'es/request.js.map'],
  scope: 'Project-maintained phin 3 callback adapter in both distributed request modules',
  patch: async (directory, manifest) => {
    if (manifest.dependencies.phin !== '^2.9.1') throw new Error('Unexpected upstream phin dependency')
    manifest.dependencies.phin = '3.7.1'
    manifest.files.push('CHANGELOG.md')
    for (const format of ['dist', 'es']) {
      const filename = path.join(directory, format, 'request.js')
      const source = await readFile(filename, 'utf8')
      const needle = "var p = require('phin');"
      if (source.split(needle).length !== 2) throw new Error(`Unexpected request adapter: ${format}`)
      await writeFile(filename, source.replace(needle, "var p = require('phin').unpromisified;"))
      const mapPath = `${filename}.map`
      const map = JSON.parse(await readFile(mapPath, 'utf8'))
      const original = "const p = require('phin');"
      if (map.sourcesContent.length !== 1 || map.sourcesContent[0].split(original).length !== 2) {
        throw new Error(`Unexpected request source map: ${format}`)
      }
      map.sourcesContent[0] = map.sourcesContent[0].replace(original, "const p = require('phin').unpromisified;")
      await writeFile(mapPath, JSON.stringify(map))
    }
  },
})
