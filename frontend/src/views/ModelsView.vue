<template>
  <!-- 模型供应商目录、加权路由元数据和受治理的连接测试。 -->
  <div>
    <PageHeader title="Model gateway" subtitle="Configure providers, pricing, health, and routing policies for primary and fallback models.">
      <template #actions><el-button :icon="Refresh" @click="load">Refresh</el-button></template>
    </PageHeader>

    <!-- 摘要数值仅描述本页面加载的数量有上限的模型目录。 -->
    <div class="stats-grid">
      <div class="stat-card"><div class="stat-label">Configured models</div><div class="stat-value">{{ models.length }}</div><div class="stat-foot">Across all providers</div></div>
      <div class="stat-card" style="--stat-color:var(--success)"><div class="stat-label">Healthy</div><div class="stat-value">{{ healthy }}</div><div class="stat-foot">Ready for routing</div></div>
      <div class="stat-card" style="--stat-color:var(--info)"><div class="stat-label">Context capacity</div><div class="stat-value">{{ maxContext }}K</div><div class="stat-foot">Largest configured window</div></div>
      <div class="stat-card" style="--stat-color:var(--warning)"><div class="stat-label">Routing policies</div><div class="stat-value">{{ routes.length }}</div><div class="stat-foot">Weighted strategies</div></div>
    </div>

    <el-card class="tabs-card">
      <el-tabs v-model="tab">
        <!-- ResourceManager 对 API 密钥引用脱敏，并在更新留空时保留原值。 -->
        <el-tab-pane label="Model catalog" name="models">
          <ResourceManager resource="models" id-key="model_id" :fields="modelFields" :columns="modelColumns">
            <template #health_status="{ row }"><StatusTag :value="row.health_status" /></template>
            <template #actions="{ row }"><el-button link type="primary" @click="openTest(row)">Test</el-button></template>
          </ResourceManager>
        </el-tab-pane>
        <!-- 路由权重是目标模型路由设计使用的配置元数据。 -->
        <el-tab-pane label="Routing policies" name="routes">
          <ResourceManager resource="model-routes" id-key="route_id" :fields="routeFields" :columns="routeColumns" />
        </el-tab-pane>
      </el-tabs>
    </el-card>

    <!-- 连接测试请求后端网关；供应商密钥永远不会进入浏览器代码。 -->
    <el-card class="tabs-card mt-24">
      <div class="flex-between"><div><h3 style="margin:0">Connection test</h3><span class="muted" style="font-size:12px">Send a test prompt through the governed model gateway.</span></div><el-tag effect="plain">{{ testResult?.mode || 'READY' }}</el-tag></div>
      <div class="form-grid mt-16">
        <el-form-item label="Model"><el-select v-model="testModelId" style="width:100%"><el-option v-for="model in models" :key="model.model_id" :label="`${model.model_name} · ${model.provider}`" :value="model.model_id" /></el-select></el-form-item>
        <el-form-item label="Test prompt"><el-input v-model="testPrompt" /></el-form-item>
      </div>
      <el-button type="primary" :loading="testing" @click="runTest">Run connection test</el-button>
      <div v-if="testResult" class="output-panel mt-16">{{ JSON.stringify(testResult, null, 2) }}</div>
    </el-card>
  </div>
</template>

<script setup lang="ts">
/** 模型网关管理与安全的连接测试结果查看。 */
import { computed, onMounted, reactive, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import { useI18n } from 'vue-i18n'
import { Refresh } from '@element-plus/icons-vue'
import { api } from '../api/http'
import PageHeader from '../components/PageHeader.vue'

const { t } = useI18n()
import StatusTag from '../components/StatusTag.vue'
import ResourceManager from '../components/ResourceManager.vue'
import type { ResourceField } from '../components/ResourceManager.vue'

// 模型和路由目录同时驱动 ResourceManager 表格与摘要卡片。
const models = ref<any[]>([])
const routes = ref<any[]>([])
const tab = ref('models')
const testing = ref(false)
const testModelId = ref<any>()
// 预置简短测试提示；未编辑时随语言切换，避免英文界面出现中文输入。
const defaultTestPrompt = computed(() => t('Please confirm that the model gateway connection is working.'))
const testPrompt = ref(defaultTestPrompt.value)
watch(defaultTestPrompt, value => {
  if (['Please confirm that the model gateway connection is working.', '请确认模型网关连接正常。'].includes(testPrompt.value)) testPrompt.value = value
})
const testResult = ref<any>(null)
// 健康状态是已持久化的配置结果，不是持续供应商探测。
const healthy = computed(() => models.value.filter(model => model.health_status === 'HEALTHY').length)
// 将最大上下文窗口换算为千 Token 单位，用于摘要卡片。
const maxContext = computed(() => Math.round(Math.max(0, ...models.value.map(model => Number(model.context_window || 0))) / 1024))
// 模型字段包含定价、容量、端点元数据和密钥环境变量引用。
const modelFields: ResourceField[] = [
  { key:'model_code', label:'Model code' }, { key:'model_name', label:'Display name' },
  { key:'provider', label:'Provider', type:'select', options:['DASHSCOPE','OPENAI','OLLAMA','ANTHROPIC','LOCAL'].map(value => ({ label:value, value })) },
  { key:'base_url', label:'Base URL' }, { key:'model_version', label:'Model version' }, { key:'api_key_ref', label:'API key environment reference', type:'password' },
  { key:'context_window', label:'Context window', type:'number', min:1024 }, { key:'max_concurrency', label:'Max concurrency', type:'number', min:1 },
  { key:'input_price', label:'Input price / 1K tokens', type:'number', min:0, step:0.000001 }, { key:'output_price', label:'Output price / 1K tokens', type:'number', min:0, step:0.000001 },
  { key:'description', label:'Description', type:'textarea' }, { key:'status', label:'Enabled', type:'switch' }
]
const modelColumns = [{ prop:'model_name', label:'Model', minWidth:180 }, { prop:'model_code', label:'Code', width:150 }, { prop:'provider', label:'Provider', width:120 }, { prop:'context_window', label:'Context', width:110 }, { prop:'health_status', label:'Health', width:120 }, { prop:'status', label:'Enabled', width:90 }]
// 基线管理接口仍以逗号分隔字符串表示备用模型 ID。
const routeFields: ResourceField[] = [
  { key:'route_name', label:'Route name' }, { key:'task_type', label:'Task type', type:'select', options:['CHAT','DIAGNOSE','EVAL','EMBEDDING'].map(value => ({ label:value, value })) },
  { key:'primary_model_id', label:'Primary model ID', type:'number', min:1 }, { key:'fallback_model_ids', label:'Fallback model IDs', placeholder:'Comma-separated IDs' },
  { key:'cost_weight', label:'Cost weight', type:'number', min:0, max:100 }, { key:'latency_weight', label:'Latency weight', type:'number', min:0, max:100 }, { key:'quality_weight', label:'Quality weight', type:'number', min:0, max:100 },
  { key:'status', label:'Enabled', type:'switch' }
]
const routeColumns = [{ prop:'route_name', label:'Route', minWidth:190 }, { prop:'task_type', label:'Task', width:120 }, { prop:'primary_model_id', label:'Primary', width:110 }, { prop:'fallback_model_ids', label:'Fallbacks', minWidth:170 }, { prop:'hit_count', label:'Hits', width:100 }, { prop:'status', label:'Enabled', width:90 }]
/** 并发加载模型和路由，并选择默认模型用于连接测试。 */
async function load() {
  const [m, r] = await Promise.all([api.get('/api/v1/resources/models', { page:1, size:200 }), api.get('/api/v1/resources/model-routes', { page:1, size:200 })])
  models.value = m.records || []; routes.value = r.records || []
  if (!testModelId.value && models.value.length) testModelId.value = models.value[0].model_id
}
/** 预选表格行对应模型，并滚动到独立连接测试卡片。 */
function openTest(row: any) { testModelId.value = row.model_id; document.querySelector('.tabs-card.mt-24')?.scrollIntoView({ behavior:'smooth' }) }
/** 发送受治理测试提示，并保留成功或失败输出用于调试。 */
async function runTest() {
  testing.value = true
  try { testResult.value = await api.post(`/api/v1/governance/models/${testModelId.value}/test`, { prompt:testPrompt.value }); ElMessage.success(t('Model connection test completed')) }
  catch (error: any) { testResult.value = { success:false, error:error.message }; ElMessage.error(error.message) } finally { testing.value = false }
}
// 首次加载目录时同时准备默认连接测试模型。
onMounted(load)
</script>
