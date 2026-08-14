import { defineConfig } from '@hey-api/openapi-ts'

export default defineConfig({
  input: '../../docs/06-api-contract.yaml',
  output: {
    path: 'src/generated',
  },
  plugins: [
    {
      name: '@hey-api/client-fetch',
      includeInEntry: true,
    },
    {
      name: '@hey-api/typescript',
    },
    {
      name: '@hey-api/sdk',
    },
  ],
})
