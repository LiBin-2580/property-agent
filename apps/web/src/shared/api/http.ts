import { client } from '@property-agent/api-client'

client.setConfig({
  credentials: 'include',
  throwOnError: true,
})

export { client }
