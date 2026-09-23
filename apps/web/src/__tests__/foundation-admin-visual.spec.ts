import { describe, expect, it } from 'vitest'
import accountListSource from '@/admin/accounts/AccountList.vue?raw'
import importWizardSource from '@/admin/imports/ImportWizardPage.vue?raw'
import confirmStepSource from '@/admin/imports/components/ConfirmStep.vue?raw'
import errorReportStepSource from '@/admin/imports/components/ErrorReportStep.vue?raw'
import uploadStepSource from '@/admin/imports/components/UploadStep.vue?raw'

const productionSources = {
  AccountList: accountListSource,
  ImportWizardPage: importWizardSource,
  UploadStep: uploadStepSource,
  ConfirmStep: confirmStepSource,
  ErrorReportStep: errorReportStepSource,
}

const legacyToken = /--(?:color-primary(?:-dark)?|color-bg(?:-page)?|color-surface-alt|color-text(?:-muted)?(?!-)|spacing-(?:xs|sm|md|lg|xl|2xl|3xl)|font-size-(?:xs|sm|base|md|lg|xl|xxl))\b/i

describe('P012 UI-3 foundation admin visual contract', () => {
  it('uses only the active visual tokens and formal UI elements', () => {
    for (const [name, source] of Object.entries(productionSources)) {
      expect(source, `${name} contains a Legacy compatibility token`).not.toMatch(legacyToken)
      expect(source, `${name} contains a hard-coded color`).not.toMatch(/#[0-9a-f]{3,8}\b/i)
      expect(source, `${name} contains a hard-coded font size`).not.toMatch(/font-size:\s*\d+px/i)
      expect(source, `${name} uses an emoji as a functional icon`).not.toContain('📄')
    }
  })

  it('preserves the internal account management actions and loading guards', () => {
    for (const operation of [
      'listInternalAccounts',
      'createInternalAccount',
      'updateInternalAccount',
      'disableInternalAccount',
      'enableInternalAccount',
      'resetInternalPassword',
    ]) expect(accountListSource).toContain(operation)
    expect(accountListSource).toContain('v-loading="loading"')
    expect(accountListSource).toContain(':loading="submitting"')
    expect(accountListSource).toContain('密码至少 8 位')
    for (const handler of ['openCreate', 'openEdit', 'confirmReset', 'confirmDisable', 'confirmEnable', 'submitForm']) {
      expect(accountListSource).toContain(`@click="${handler}`)
    }
    expect(accountListSource).toContain('width="min(480px, calc(100vw - var(--spacing-8)))"')
  })

  it('preserves all import phases, polling interval and timer cleanup', () => {
    expect(importWizardSource).toContain("type Phase = 'upload' | 'polling' | 'invalid' | 'ready' | 'success' | 'failed'")
    expect(importWizardSource.match(/window\.setInterval\(\(\) => void refreshBatch\(\), 2000\)/g)).toHaveLength(2)
    expect(importWizardSource).toContain('onBeforeUnmount(stopPolling)')
    for (const status of ['UPLOADED', 'VALIDATING', 'INVALID', 'READY', 'CONFIRMED', 'FAILED']) {
      expect(importWizardSource).toContain(status)
    }
  })

  it('preserves file validation and duplicate-upload protection', () => {
    expect(uploadStepSource).toContain('const MAX_BYTES = 10 * 1024 * 1024')
    expect(uploadStepSource).toContain("endsWith('.xlsx')")
    expect(uploadStepSource).toContain('if (uploading.value) return')
    expect(uploadStepSource).toContain(':disabled="uploading"')
    expect(uploadStepSource).toContain(':loading="uploading"')
    expect(uploadStepSource).toContain(':on-change="handleUploadChange"')
  })

  it('preserves error recovery and stable confirm idempotency', () => {
    for (const operation of ['listImportErrors', 'downloadImportErrorReport', 'revalidateImport']) {
      expect(errorReportStepSource).toContain(operation)
    }
    expect(errorReportStepSource).toContain("emit('reuploaded')")
    expect(errorReportStepSource).toContain(':loading="revalidating"')
    for (const handler of ['loadErrors', 'downloadReport', 'revalidate']) {
      expect(errorReportStepSource).toContain(`@click="${handler}"`)
    }
    expect(confirmStepSource).toContain('`confirm:${props.batch.id}`')
    expect(confirmStepSource).toContain("'Idempotency-Key': idempotencyKey")
    expect(confirmStepSource).toContain(':loading="confirming"')
    expect(confirmStepSource).toContain('写入失败将整批回滚且无部分数据')
    expect(confirmStepSource).toContain('@click="openConfirm"')
    expect(confirmStepSource).toContain('@click="doConfirm"')
    expect(confirmStepSource).toContain('width="min(480px, calc(100vw - var(--spacing-8)))"')
  })
})
