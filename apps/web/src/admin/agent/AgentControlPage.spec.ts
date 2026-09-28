import { describe, expect, it } from 'vitest'
import source from './AgentControlPage.vue?raw'

describe('AgentControlPage presentation contract', () => {
  it('renders the API operatedBy field instead of a non-existent alias', () => {
    expect(source).toContain('prop="operatedBy"')
    expect(source).not.toContain('prop="operatedByName"')
  })

  it('keeps control and failed-task actions visible at the right edge', () => {
    const fixedActionColumns = source.match(/label="操作"\s+width="\d+"\s+fixed="right"/g)
    expect(fixedActionColumns).toHaveLength(2)
  })

  it('uses stable idempotency attempts and duplicate guards for pause and resume', () => {
    expect(source).toContain('pauseAttempt.value')
    expect(source).toContain('resumeAttempt.value')
    expect(source).toContain("'Idempotency-Key': pauseAttempt.value.key")
    expect(source).toContain("'Idempotency-Key': resumeAttempt.value.key")
    expect(source).toMatch(/doPause\(\)[\s\S]*if \(pauseLoading\.value\) return/)
    expect(source).toMatch(/doResume\(\)[\s\S]*if \(resumeLoading\.value\) return/)
  })

  it('refreshes controls for state or version conflicts without a current snapshot', () => {
    expect(source).toContain('isStateOrVersionConflict(error)')
    expect(source).toMatch(/isStateOrVersionConflict\(error\)[\s\S]*await loadControls\(\)/)
  })
})
