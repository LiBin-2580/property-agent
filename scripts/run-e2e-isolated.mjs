#!/usr/bin/env node
// 以独立预览端口运行 Playwright E2E，避免复用本机旧 5173 Vite 开发服务的过期模块缓存。
// 用法：npm run test:e2e:isolated -- e2e/p018-phase2-wiki-workbench.spec.ts --reporter=list

import { spawnSync } from 'node:child_process'

const isWindows = process.platform === 'win32'
const npxCmd = isWindows ? 'npx.cmd' : 'npx'

const res = spawnSync(npxCmd, ['playwright', 'test', ...process.argv.slice(2)], {
  stdio: 'inherit',
  shell: isWindows,
  env: {
    ...process.env,
    PLAYWRIGHT_ISOLATED: '1',
  },
})

process.exit(res.status ?? 1)
