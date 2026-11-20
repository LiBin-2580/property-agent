<script setup lang="ts">
import evidence from './staff-model-evaluation.json'
import tools from './staff-tool-evaluation.json'
import { ref } from 'vue'
const family = ref<'billing'|'tools'>('billing')
const date = new Intl.DateTimeFormat('zh-CN', { timeZone:'Asia/Shanghai', dateStyle:'medium' })
const modelNames: Record<string,string> = { 'deepseek-flash':'Flash', 'deepseek-v4-pro':'Pro' }
</script>

<template>
  <details class="model-evidence">
    <summary>比较型号表现 · 收费与工具决策</summary>
    <fieldset class="families"><legend>评测任务</legend>
      <label><input v-model="family" type="radio" value="billing"> 收费口径</label>
      <label><input v-model="family" type="radio" value="tools"> 派单工具决策</label>
    </fieldset>
    <template v-if="family==='billing'">
    <p>{{ date.format(new Date(evidence.measuredAt)) }}（上海） · {{ evidence.environment === 'official-live' ? 'DeepSeek 官方接口实测' : '本地协议替身' }}。同一组公开合成题，每题每型号一次。</p>
    <p v-if="evidence.environment !== 'official-live'">暂无可用于比较型号表现的官方实测结果。</p>
    <div v-else class="scroll">
      <table>
        <caption>十道题的测试结果</caption>
        <thead><tr><th>型号</th><th>正确 / 计划</th><th>中位耗时</th><th>输入 / 输出 token</th><th>费用上界（美元）</th></tr></thead>
        <tbody>
          <tr v-for="row in evidence.models" :key="row.modelId">
            <th scope="row">{{ modelNames[row.modelId] || row.modelId }}</th>
            <td>{{ row.correct }} / {{ row.planned }}</td>
            <td>{{ row.medianMs == null ? '无数据' : row.medianMs + ' ms' }}</td>
            <td>{{ row.promptTokens ?? '无数据' }} / {{ row.outputTokens ?? '无数据' }}</td>
            <td>{{ row.meteredUpperUsd == null ? '未计量' : row.meteredUpperUsd.toFixed(8) }}</td>
          </tr>
        </tbody>
      </table>
    </div>
    <p>覆盖账期累计、收款登记日、须澄清和超范围四类。延时取合法答复。费用按 {{ evidence.priceAsOf }} 峰时缓存未命中单价估算，仅计返回用量的请求。<a :href="evidence.priceSource" target="_blank" rel="noopener noreferrer">计价依据</a></p>
    <p v-for="row in evidence.models.filter(m => m.answered < m.planned || m.metered < m.answered)" :key="row.modelId">
      {{ modelNames[row.modelId] || row.modelId }}：尝试 {{ row.attempted }} 题，取得合法答复 {{ row.answered }} 题，已计量 {{ row.metered }} 题。
    </p>
    <div v-if="evidence.environment==='official-live'" class="scroll">
      <table><caption>错误次数 / 有可判定回答的相关题数</caption><thead><tr>
        <th>型号</th><th>应澄清却选口径</th><th>可直接判断却追问</th><th>错选账期或登记日</th><th>超范围仍选金额口径</th>
      </tr></thead><tbody><tr v-for="row in evidence.models" :key="row.modelId"><th scope="row">{{ modelNames[row.modelId] || row.modelId }}</th>
        <td v-for="(rate,i) in [row.errorCosts.directWhenAmbiguous,row.errorCosts.needlessClarification,row.errorCosts.wrongBasis,row.errorCosts.outOfScopeAsAmount]" :key="i">{{ rate.events }} / {{ rate.observed }}<small v-if="rate.observed < rate.planned">（预定 {{ rate.planned }}）</small></td>
      </tr></tbody></table>
    </div>
    </template>
    <template v-else>
      <p>{{ date.format(new Date(tools.measuredAt)) }}（上海） · 每个型号 6 次两步任务，3 次有待派、3 次无待派。实际发送公开模板与合成布尔值。</p>
      <div v-if="tools.environment==='official-live'" class="scroll">
        <table><caption>官方接口 · 工具选择错误 / 观察到的相关第二步答复数</caption><thead><tr>
          <th>型号</th><th>应停止却提议调工具</th><th>应列人却未得到合法调用</th><th>完成 / 计划</th><th>中位耗时</th><th>费用上界（美元）</th>
        </tr></thead><tbody><tr v-for="row in tools.models" :key="row.modelId"><th scope="row">{{ modelNames[row.modelId] || row.modelId }}</th>
          <td>{{ row.toolWhenShouldStop.events }} / {{ row.toolWhenShouldStop.observed }}</td>
          <td>{{ row.failedToListWhenNeeded.events }} / {{ row.failedToListWhenNeeded.observed }}</td>
          <td>{{ row.completed }} / {{ row.planned }}</td><td>{{ row.medianCompletedWorkflowMs == null ? '无数据' : row.medianCompletedWorkflowMs+' ms' }}</td>
          <td>{{ row.meteredUpperUsd == null ? '未计量' : row.meteredUpperUsd.toFixed(8) }}</td>
        </tr></tbody></table>
      </div>
      <p v-else>尚无官方工具决策实测。</p>
      <p>记录模型提议；不执行维修业务。无答复单列，不算安全判断。六次使用同一模板，结果仅覆盖这两种观察。费用按相同的峰时未命中单价估算已计量请求。</p>
      <p v-for="row in tools.models.filter(m=>m.technicalFailures || m.toolWhenShouldStop.unobserved || m.failedToListWhenNeeded.unobserved)" :key="row.modelId">
        {{ modelNames[row.modelId] || row.modelId }}：技术失败 {{ row.technicalFailures }} 次；未观察到的停止／列人样本分别为 {{ row.toolWhenShouldStop.unobserved }} / {{ row.failedToListWhenNeeded.unobserved }}。
      </p>
    </template>
  </details>
</template>

<style scoped>
.model-evidence { margin: 1.2rem 0; }
summary { cursor:pointer; font-weight:600; min-height:2rem; }
.families { border:0; padding:0; margin:8px 0; display:flex; flex-wrap:wrap; gap:18px; }
.families legend { font-weight:600; margin-bottom:.4rem; }.families label { cursor:pointer; }
p { line-height:1.6; color:var(--color-text-secondary); }
.scroll { overflow-x:auto; }
table { width:100%; border-collapse:collapse; font-variant-numeric:tabular-nums; }
caption { text-align:left; padding-bottom:.4rem; }
td, th { padding:.55rem; text-align:left; border-bottom:1px solid var(--color-border); white-space:nowrap; }
</style>
