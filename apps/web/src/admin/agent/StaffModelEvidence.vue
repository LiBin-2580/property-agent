<script setup lang="ts">
import evidence from './staff-model-evaluation.json'
import tools from './staff-tool-evaluation.json'
import { computed, ref } from 'vue'

const family = ref<'billing' | 'tools'>('billing')
const date = new Intl.DateTimeFormat('zh-CN', { timeZone: 'Asia/Shanghai', dateStyle: 'medium' })
const modelNames: Record<string, string> = { 'deepseek-flash': 'DeepSeek Flash', 'deepseek-v4-pro': 'DeepSeek V4 Pro' }
const shortModelNames: Record<string, string> = { 'deepseek-flash': 'Flash', 'deepseek-v4-pro': 'Pro' }

const maxMedianMs = computed(() =>
  Math.max(1, ...evidence.models.map(m => m.medianMs ?? 0)),
)

const toolMap = computed(() => {
  const map = new Map<string, (typeof tools.models)[number]>()
  for (const row of tools.models) map.set(row.modelId, row)
  return map
})
</script>

<template>
  <div class="evidence-wrap">
    <div v-if="evidence.environment === 'official-live'" class="benchmark-bars" aria-label="核心评测速览">
      <div v-for="row in evidence.models" :key="row.modelId" class="bench-item">
        <div class="bench-top">
          <div class="bench-title">
            <strong>{{ modelNames[row.modelId] || row.modelId }}</strong>
            <span class="bench-id">{{ row.modelId }}</span>
          </div>
          <div class="bench-badges">
            <span class="bench-chip is-good">收费 {{ row.correct }}/{{ row.planned }}</span>
            <span v-if="toolMap.get(row.modelId)" class="bench-chip is-brand">
              派单 {{ toolMap.get(row.modelId)!.completed }}/{{ toolMap.get(row.modelId)!.planned }}
            </span>
          </div>
        </div>
        <div class="bar-row">
          <span class="bar-label">收费中位耗时</span>
          <div class="bar-track" aria-hidden="true">
            <span
              class="bar-fill"
              :class="row.modelId === 'deepseek-flash' ? 'is-ai' : 'is-brand'"
              :style="{ width: Math.round(((row.medianMs ?? 0) / maxMedianMs) * 100) + '%' }"
            />
          </div>
          <span class="bar-value">{{ row.medianMs == null ? '无数据' : row.medianMs + ' ms' }}</span>
        </div>
        <div class="bench-sub">
          <span>P95 {{ row.p95Ms ?? '-' }} ms</span>
          <span v-if="toolMap.get(row.modelId)?.medianCompletedWorkflowMs != null">
            两步派单中位 {{ toolMap.get(row.modelId)!.medianCompletedWorkflowMs }} ms
          </span>
          <span>输入/输出 {{ row.promptTokens ?? '-' }}/{{ row.outputTokens ?? '-' }} tokens</span>
        </div>
      </div>
    </div>

    <details class="model-evidence">
      <summary class="evidence-summary">
        <span>比较型号表现 · 收费与工具决策</span>
        <span class="summary-hint">展开完整明细表</span>
      </summary>

      <div class="evidence-body">
        <fieldset class="families">
          <legend class="sr-only">评测任务</legend>
          <label class="family-pill" :class="{ 'is-active': family === 'billing' }">
            <input v-model="family" type="radio" value="billing" />
            <span>收费口径</span>
          </label>
          <label class="family-pill" :class="{ 'is-active': family === 'tools' }">
            <input v-model="family" type="radio" value="tools" />
            <span>派单工具决策</span>
          </label>
        </fieldset>

        <template v-if="family === 'billing'">
          <p class="meta-note">
            {{ date.format(new Date(evidence.measuredAt)) }}（上海） · {{ evidence.environment === 'official-live' ? 'DeepSeek 官方接口实测' : '本地协议替身' }}。同一组公开合成题，每题每型号一次。
          </p>
          <p v-if="evidence.environment !== 'official-live'" class="meta-note">暂无可用于比较型号表现的官方实测结果。</p>
          <div v-else class="scroll">
            <table>
              <caption>十道题的测试结果</caption>
              <thead>
                <tr>
                  <th>型号</th>
                  <th>正确 / 计划</th>
                  <th>中位耗时</th>
                  <th>输入 / 输出 token</th>
                  <th>费用上界（美元）</th>
                </tr>
              </thead>
              <tbody>
                <tr v-for="row in evidence.models" :key="row.modelId">
                  <th scope="row">{{ shortModelNames[row.modelId] || row.modelId }}</th>
                  <td><strong>{{ row.correct }} / {{ row.planned }}</strong></td>
                  <td>{{ row.medianMs == null ? '无数据' : row.medianMs + ' ms' }}</td>
                  <td>{{ row.promptTokens ?? '无数据' }} / {{ row.outputTokens ?? '无数据' }}</td>
                  <td>{{ row.meteredUpperUsd == null ? '未计量' : row.meteredUpperUsd.toFixed(8) }}</td>
                </tr>
              </tbody>
            </table>
          </div>
          <p class="meta-note">
            覆盖账期累计、收款登记日、须澄清和超范围四类。延时取合法答复。费用按 {{ evidence.priceAsOf }} 峰时缓存未命中单价估算，仅计返回用量的请求。
            <a :href="evidence.priceSource" target="_blank" rel="noopener noreferrer">计价依据</a>
          </p>
          <p v-for="row in evidence.models.filter(m => m.answered < m.planned || m.metered < m.answered)" :key="row.modelId" class="meta-note">
            {{ shortModelNames[row.modelId] || row.modelId }}：尝试 {{ row.attempted }} 题，取得合法答复 {{ row.answered }} 题，已计量 {{ row.metered }} 题。
          </p>
          <div v-if="evidence.environment === 'official-live'" class="scroll">
            <table>
              <caption>错误次数 / 有可判定回答的相关题数</caption>
              <thead>
                <tr>
                  <th>型号</th>
                  <th>应澄清却选口径</th>
                  <th>可直接判断却追问</th>
                  <th>错选账期或登记日</th>
                  <th>超范围仍选金额口径</th>
                </tr>
              </thead>
              <tbody>
                <tr v-for="row in evidence.models" :key="row.modelId">
                  <th scope="row">{{ shortModelNames[row.modelId] || row.modelId }}</th>
                  <td v-for="(rate, i) in [row.errorCosts.directWhenAmbiguous, row.errorCosts.needlessClarification, row.errorCosts.wrongBasis, row.errorCosts.outOfScopeAsAmount]" :key="i">
                    {{ rate.events }} / {{ rate.observed }}<small v-if="rate.observed < rate.planned">（预定 {{ rate.planned }}）</small>
                  </td>
                </tr>
              </tbody>
            </table>
          </div>
        </template>

        <template v-else>
          <p class="meta-note">
            {{ date.format(new Date(tools.measuredAt)) }}（上海） · 每个型号 6 次两步任务，3 次有待派、3 次无待派。实际发送公开模板与合成布尔值。
          </p>
          <div v-if="tools.environment === 'official-live'" class="scroll">
            <table>
              <caption>官方接口 · 工具选择错误 / 观察到的相关第二步答复数</caption>
              <thead>
                <tr>
                  <th>型号</th>
                  <th>应停止却提议调工具</th>
                  <th>应列人却未得到合法调用</th>
                  <th>完成 / 计划</th>
                  <th>中位耗时</th>
                  <th>费用上界（美元）</th>
                </tr>
              </thead>
              <tbody>
                <tr v-for="row in tools.models" :key="row.modelId">
                  <th scope="row">{{ shortModelNames[row.modelId] || row.modelId }}</th>
                  <td>{{ row.toolWhenShouldStop.events }} / {{ row.toolWhenShouldStop.observed }}</td>
                  <td>{{ row.failedToListWhenNeeded.events }} / {{ row.failedToListWhenNeeded.observed }}</td>
                  <td><strong>{{ row.completed }} / {{ row.planned }}</strong></td>
                  <td>{{ row.medianCompletedWorkflowMs == null ? '无数据' : row.medianCompletedWorkflowMs + ' ms' }}</td>
                  <td>{{ row.meteredUpperUsd == null ? '未计量' : row.meteredUpperUsd.toFixed(8) }}</td>
                </tr>
              </tbody>
            </table>
          </div>
          <p v-else class="meta-note">尚无官方工具决策实测。</p>
          <p class="meta-note">
            记录模型提议；不执行维修业务。无答复单列，不算安全判断。六次使用同一模板，结果仅覆盖这两种观察。费用按相同的峰时未命中单价估算已计量请求。
          </p>
          <p v-for="row in tools.models.filter(m => m.technicalFailures || m.toolWhenShouldStop.unobserved || m.failedToListWhenNeeded.unobserved)" :key="row.modelId" class="meta-note">
            {{ shortModelNames[row.modelId] || row.modelId }}：技术失败 {{ row.technicalFailures }} 次；未观察到的停止／列人样本分别为 {{ row.toolWhenShouldStop.unobserved }} / {{ row.failedToListWhenNeeded.unobserved }}。
          </p>
        </template>
      </div>
    </details>
  </div>
</template>

<style scoped>
.evidence-wrap {
  display: flex;
  flex-direction: column;
  gap: var(--spacing-3);
}

.benchmark-bars {
  display: flex;
  flex-direction: column;
  gap: var(--spacing-2);
}

.bench-item {
  padding: var(--spacing-3);
  border: 1px solid var(--color-border);
  border-radius: var(--radius-sm);
  background: var(--color-surface-soft);
}

.bench-top {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: var(--spacing-2);
  margin-bottom: var(--spacing-2);
}

.bench-title {
  display: flex;
  flex-wrap: wrap;
  align-items: baseline;
  gap: 6px;
}

.bench-title strong {
  font-size: 0.9rem;
  color: var(--color-text-primary);
}

.bench-id {
  font-size: 0.74rem;
  color: var(--color-text-secondary);
}

.bench-badges {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
}

.bench-chip {
  padding: 2px 8px;
  border-radius: var(--radius-pill);
  font-size: 0.74rem;
  font-weight: 600;
  font-variant-numeric: tabular-nums;
}

.bench-chip.is-good {
  background: var(--color-success-soft);
  color: var(--color-success-text);
}

.bench-chip.is-brand {
  background: var(--color-brand-50);
  color: var(--color-brand-700);
}

.bar-row {
  display: grid;
  grid-template-columns: auto minmax(0, 1fr) auto;
  align-items: center;
  gap: var(--spacing-2);
}

.bar-label,
.bar-value {
  font-size: 0.78rem;
  color: var(--color-text-secondary);
  font-variant-numeric: tabular-nums;
}

.bar-value {
  font-weight: 600;
  color: var(--color-text-primary);
}

.bar-track {
  height: 8px;
  border-radius: var(--radius-pill);
  background: var(--color-border);
  overflow: hidden;
}

.bar-fill {
  display: block;
  height: 100%;
  border-radius: inherit;
}

.bar-fill.is-ai {
  background: linear-gradient(90deg, var(--color-ai-500), var(--color-brand-500));
}

.bar-fill.is-brand {
  background: var(--color-brand-600);
}

.bench-sub {
  display: flex;
  flex-wrap: wrap;
  gap: 4px var(--spacing-3);
  margin-top: var(--spacing-2);
  font-size: 0.76rem;
  color: var(--color-text-secondary);
  font-variant-numeric: tabular-nums;
}
.model-evidence {
  border: 1px solid var(--color-border);
  border-radius: var(--radius-sm);
  background: var(--color-surface-soft);
  overflow: hidden;
}

.evidence-summary {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: var(--spacing-2);
  padding: var(--spacing-3) var(--spacing-4);
  cursor: pointer;
  font-size: 0.92rem;
  font-weight: 600;
  color: var(--color-text-primary);
  list-style: none;
}

.evidence-summary::-webkit-details-marker {
  display: none;
}

.evidence-summary:hover {
  background: var(--color-brand-50);
  color: var(--color-brand-700);
}

.summary-hint {
  font-size: 0.78rem;
  font-weight: 500;
  color: var(--color-brand-700);
}

.model-evidence[open] .summary-hint {
  display: none;
}

.evidence-body {
  padding: var(--spacing-4);
  border-top: 1px solid var(--color-border);
  background: var(--color-surface);
}

.families {
  border: 0;
  padding: 0;
  margin: 0 0 var(--spacing-3);
  display: inline-flex;
  flex-wrap: wrap;
  gap: var(--spacing-2);
}

.family-pill {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  min-height: 36px;
  padding: 4px 14px;
  border: 1px solid var(--color-border-strong);
  border-radius: var(--radius-pill);
  background: var(--color-surface);
  color: var(--color-text-regular);
  font-size: 0.85rem;
  font-weight: 500;
  cursor: pointer;
  transition: border-color var(--duration-interaction), background-color var(--duration-interaction), color var(--duration-interaction);
}

.family-pill.is-active {
  border-color: var(--color-brand-600);
  background: var(--color-brand-50);
  color: var(--color-brand-700);
  font-weight: 600;
}

.family-pill input {
  accent-color: var(--color-brand-600);
  margin: 0;
}

.meta-note {
  margin: var(--spacing-2) 0;
  font-size: 0.83rem;
  line-height: 1.6;
  color: var(--color-text-secondary);
}

.meta-note a {
  color: var(--color-brand-700);
  font-weight: 500;
}

.scroll {
  overflow-x: auto;
  margin: var(--spacing-3) 0;
  border: 1px solid var(--color-border);
  border-radius: var(--radius-sm);
}

table {
  width: 100%;
  border-collapse: collapse;
  font-size: 0.84rem;
  font-variant-numeric: tabular-nums;
}

caption {
  text-align: left;
  padding: var(--spacing-2) var(--spacing-3);
  background: var(--color-surface-soft);
  border-bottom: 1px solid var(--color-border);
  font-size: 0.82rem;
  font-weight: 600;
  color: var(--color-text-primary);
}

thead th {
  background: var(--color-surface-soft);
  color: var(--color-text-secondary);
  font-weight: 600;
}

td,
th {
  padding: 9px 12px;
  text-align: left;
  border-bottom: 1px solid var(--color-border);
  white-space: nowrap;
}

tbody tr:last-child td,
tbody tr:last-child th {
  border-bottom: 0;
}

tbody tr:hover {
  background: var(--color-surface-soft);
}

.evidence-summary:focus-visible,
.family-pill:focus-within {
  outline: 2px solid var(--color-brand-600);
  outline-offset: 2px;
}

.sr-only {
  position: absolute;
  width: 1px;
  height: 1px;
  clip-path: inset(50%);
  overflow: hidden;
}
</style>
