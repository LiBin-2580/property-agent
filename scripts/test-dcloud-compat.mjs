import assert from 'node:assert/strict'
import http from 'node:http'
import { createRequire } from 'node:module'
import test from 'node:test'

const require = createRequire(import.meta.url)
const Jimp = require('jimp')

async function withinDeadline(promise) {
  let timer
  try {
    return await Promise.race([
      promise,
      new Promise((_, reject) => {
        timer = setTimeout(() => reject(new Error('Image request did not settle in 2 seconds')), 2000)
      }),
    ])
  } finally {
    clearTimeout(timer)
  }
}

test('Jimp local and loopback image IO remains compatible with patched phin', async t => {
  const image = new Jimp(2, 2, 0xff0000ff)
  const png = await withinDeadline(image.getBufferAsync(Jimp.MIME_PNG))
  const server = http.createServer((request, response) => {
    if (request.url === '/disconnect') {
      request.socket.destroy()
      return
    }
    if (request.url === '/missing') {
      response.writeHead(404, { 'content-type': 'text/plain' })
      response.end('not found')
      return
    }
    response.writeHead(200, { 'content-type': 'image/png' })
    response.end(png)
  })
  await new Promise(resolve => server.listen(0, '127.0.0.1', resolve))
  const base = `http://127.0.0.1:${server.address().port}`
  try {
    await t.test('local PNG encode and decode', async () => {
      const decoded = await withinDeadline(Jimp.read(png))
      assert.equal(decoded.bitmap.width, 2)
      assert.equal(decoded.getPixelColor(0, 0), 0xff0000ff)
    })
    await t.test('HTTP PNG decode succeeds', async () => {
      const decoded = await withinDeadline(Jimp.read(`${base}/fixture.png`))
      assert.equal(decoded.bitmap.height, 2)
      assert.equal(decoded.getPixelColor(1, 1), 0xff0000ff)
    })
    for (const endpoint of ['missing', 'disconnect']) {
      await t.test(`${endpoint} rejects promptly`, async () => {
        await assert.rejects(withinDeadline(Jimp.read(`${base}/${endpoint}`)), error => {
          assert.doesNotMatch(error.message, /did not settle/)
          return true
        })
      })
    }
  } finally {
    server.closeAllConnections()
    await new Promise(resolve => server.close(resolve))
  }
})
