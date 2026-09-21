// Opt-in real Nginx -> Java -> MinIO smoke. Never touches existing UAT orders.
import assert from 'node:assert/strict'
import { readFile, writeFile, mkdir } from 'node:fs/promises'

assert.equal(process.env.P012_PROXY_ACTIONS, '1', 'Set P012_PROXY_ACTIONS=1 for labelled fixture writes')
const base = process.env.P012_PROXY_BASE_URL || 'http://localhost/api/v1'
const samplePath = new URL('../evidence/P012-6-proxy-upload-sample.json', import.meta.url)
const env = key => { assert(process.env[key], `Missing ${key}`); return process.env[key] }
function client() {
  const cookies = new Map()
  return async (route, method = 'GET', body, extra = {}, csrf = true) => {
    const form = body instanceof FormData
    const response = await fetch(base + route, {
      method, headers: { ...(!form ? { 'Content-Type': 'application/json' } : {}),
        Cookie: [...cookies].map(([k, v]) => `${k}=${v}`).join('; '),
        ...(csrf && cookies.has('XSRF-TOKEN') ? { 'X-XSRF-TOKEN': cookies.get('XSRF-TOKEN') } : {}), ...extra },
      body: body === undefined ? undefined : form ? body : JSON.stringify(body), signal: AbortSignal.timeout(60000),
    })
    for (const raw of response.headers.getSetCookie()) {
      const pair = raw.split(';')[0], i = pair.indexOf('=')
      cookies.set(pair.slice(0, i), pair.slice(i + 1))
    }
    const text = await response.text()
    let data
    try { data = text ? JSON.parse(text) : null } catch { data = { nonJsonResponse: true } }
    return { status: response.status, data }
  }
}
function ok(response, status = 200) { assert.equal(response.status, status, JSON.stringify(response.data)); return response.data }
function imageForm(size, count = 1) {
  // Small valid PNG followed by padding: tests byte boundaries, not image quality.
  const image = Buffer.alloc(size)
  Buffer.from('iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+aD1sAAAAASUVORK5CYII=', 'base64').copy(image)
  const form = new FormData()
  for (let i = 0; i < count; i++) form.append('files', new Blob([image], { type: 'image/png' }), `p012-boundary-${i}.png`)
  return form
}
const manager = client(), owner = client(), repair = client()
try {
  ok(await manager('/auth/internal/login', 'POST', { username: env('MINIAPP_MANAGER_USERNAME'), password: env('MINIAPP_MANAGER_PASSWORD') }))
  const me = ok(await owner('/auth/owner/login', 'POST', { phone: env('MINIAPP_OWNER_PHONE'), password: env('MINIAPP_OWNER_PASSWORD') }))
  const repairer = ok(await repair('/auth/internal/login', 'POST', { username: env('MINIAPP_REPAIR_USERNAME'), password: env('MINIAPP_REPAIR_PASSWORD') }))
  let sample
  try { sample = JSON.parse(await readFile(samplePath, 'utf8')) } catch (error) { if (error.code !== 'ENOENT') throw error }
  if (!sample) {
    const key = `p012-proxy-${Date.now()}`
    sample = ok(await manager('/work-orders', 'POST', { unitId: me.units[0].unitId, category: '水管维修',
      description: `P012-6 代理上传边界 ${key}`, contactPhone: me.phone }, { 'Idempotency-Key': key }), 201)
    sample = ok(await manager(`/work-orders/${sample.id}/assignments`, 'POST', { repairerId: repairer.accountId, reason: 'P012-6 代理上传验收' },
      { 'If-Match': sample.version, 'Idempotency-Key': `${key}-assign` }))
    await mkdir(new URL('../evidence/', import.meta.url), { recursive: true })
    await writeFile(samplePath, JSON.stringify({ id: sample.id, no: sample.no }, null, 2) + '\n')
  }
  const detail = () => manager(`/work-orders/${sample.id}`).then(response => ok(response))
  const before = await detail()
  assert(before.description.startsWith('P012-6 代理上传边界 '))
  assert.equal(before.assignedRepairerId, repairer.accountId)
  const route = `/repair/work-orders/${sample.id}/attachments`
  console.log(`PROXY_SAMPLE id=${sample.id} no=${sample.no} count=${before.attachments.length}`)
  if (process.argv.includes('--probe')) {
    const probe = await repair(route, 'POST', imageForm(2 * 1024 * 1024))
    console.log(`PROXY_2MIB_STATUS=${probe.status}`)
    ok(probe, 201)
  } else {
    if (!before.attachments.some(file => file.sizeBytes === 10 * 1024 * 1024)) {
      assert(before.attachments.length < 9, 'Fixture has no remaining slot for boundary image')
      ok(await repair(route, 'POST', imageForm(10 * 1024 * 1024)), 201)
    }
    const accepted = await detail()
    assert(accepted.attachments.some(file => file.sizeBytes === 10 * 1024 * 1024), 'Exact 10 MiB file must be stored')
    const oversized = await repair(route, 'POST', imageForm(10 * 1024 * 1024 + 1))
    assert.equal(oversized.status, 400)
    assert.equal(oversized.data.code, 'INVALID_FILE')
    assert.equal((await detail()).attachments.length, accepted.attachments.length)
    const noCsrf = await repair(route, 'POST', imageForm(2 * 1024 * 1024), {}, false)
    assert.equal(noCsrf.status, 403)
    assert.equal((await detail()).attachments.length, accepted.attachments.length)
    const remaining = 9 - accepted.attachments.length
    if (remaining > 0) ok(await repair(route, 'POST', imageForm(100, remaining)), 201)
    const capacity = await repair(route, 'POST', imageForm(100))
    assert.equal(capacity.status, 400)
    assert.equal(capacity.data.code, 'INVALID_FILE')
    assert.equal((await detail()).attachments.length, 9)
    console.log('PROXY_PASS exact10MiB=201 oversized=400 csrfMissing=403 countLimit=400 finalCount=9')
  }
} finally {
  await Promise.allSettled([manager('/auth/internal/logout', 'POST'), owner('/auth/owner/logout', 'POST'), repair('/auth/internal/logout', 'POST')])
}
