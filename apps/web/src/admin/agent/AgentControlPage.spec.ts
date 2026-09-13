import { describe, expect, it } from 'vitest'
import source from './AgentControlPage.vue?raw'

describe('AgentControlPage presentation contract', () => {
  it('renders the API operatedBy field instead of a non-existent alias', () => {
    expect(source).toContain('prop="operatedBy"')
    expect(source).not.toContain('prop="operatedByName"')
  })

  it('keeps control and failed-task actions visible at the right edge', () => {
    const fixedActionColumns = source.match(/label="操作"\s+width="(?:100|160)"\s+fixed="right"/g)
    expect(fixedActionColumns).toHaveLength(2)
  })
})
