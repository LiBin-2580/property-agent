import { fileURLToPath } from 'node:url'
import { defineConfig } from 'vitest/config'
import { compileScript, parse } from '@vue/compiler-sfc'
import { transformWithEsbuild } from 'vite'

export default defineConfig({
  // Exercise the actual page setup/actions in Node; platform APIs are mocked by
  // the tests. This does not pretend to validate WeChat layout or lifecycle wiring.
  plugins: [{
    name: 'page-script-tests',
    async transform(source, id) {
      if (!id.endsWith('.vue')) return
      const { descriptor } = parse(source, { filename: id })
      const script = compileScript(descriptor, { id })
      return transformWithEsbuild(script.content, id + '.ts', { loader: 'ts' })
    },
  }],
  resolve: {
    alias: {
      '@': fileURLToPath(new URL('./src', import.meta.url)),
    },
  },
  test: {
    environment: 'node',
    include: ['tests/**/*.spec.ts'],
  },
})
