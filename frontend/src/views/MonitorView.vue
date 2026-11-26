<template>
  <!-- 只读运行记录、工作流控制和单次运行执行轨迹。 -->
  <div>
    <PageHeader title="Runtime monitor" subtitle="Trace Agent runs, inspect steps and messages, and monitor token and tool consumption.">
      <template #actions><el-button :icon="Refresh" @click="refresh">Refresh</el-button></template>
    </PageHeader>

    <!-- 指标只汇总本页面加载的数量有上限的运行列表。 -->
    <div class="metric-strip">
      <div class="metric-box"><span>Total runs</span><strong>{{ runs.length }}</strong></div>
      <div class="metric-box"><span>Successful runs</span><strong>{{ successRate }}%</strong></div>
      <div class="metric-box"><span>Tokens processed</span><strong>{{ compact(tokens) }}</strong></div>
    </div>

    <el-card class="tabs-card">
      <el-tabs v-model="tab">
        <!-- 轨迹通过专用运行详情接口加载，返回按顺序排列的执行步骤。 -->
        <el-tab-pane label="Runs" name="runs">
          <ResourceManager resource="runs" id-key="run_id" :editable="false" :deletable="false" :creatable="false" :columns="runColumns">
            <template #state="{ row }"><StatusTag :value="row.state" /></template>
            <template #actions="{ row }"><el-button link type="primary" @click="openRun(row)">Trace</el-button></template>
          </ResourceManager>
        </el-tab-pane>
        <el-tab-pane label="Sessions" name="sessions"><ResourceManager resource="sessions" id-key="session_id" :editable="false" :deletable="false" :creatable="false" :columns="sessionColumns" /></el-tab-pane>
        <el-tab-pane label="Messages" name="messages"><ResourceManager resource="messages" id-key="msg_id" :editable="false" :deletable="false" :creatable="false" :columns="messageColumns"><template #role="{ row }"><StatusTag :value="row.role" /></template></ResourceManager></el-tab-pane>
        <el-tab-pane label="Tool invocations" name="tools"><ResourceManager resource="tool-logs" id-key="log_id" :editable="false" :deletable="false" :creatable="false" :columns="toolColumns"><template #status="{ row }"><StatusTag :value="row.status" /></template></ResourceManager></el-tab-pane>
        <el-tab-pane label="Token usage" name="tokens"><ResourceManager resource="token-usage" id-key="usage_id" :editable="false" :deletable="false" :creatable="false" :columns="usageColumns" /></el-tab-pane>
        <!-- 任务操作复用 KnowledgeView 的协作式暂停、恢复和取消流程。 -->
        <el-tab-pane label="Workflow tasks" name="workflows"><ResourceManager resource="workflow-tasks" id-key="task_id" :editable="false" :deletable="false" :creatable="false" :columns="workflowColumns"><template #state="{ row }"><StatusTag :value="row.state" /></template><template #actions="{ row }"><el-button link type="primary" @click="taskAction(row, 'pause')" v-if="row.state === 'RUNNING'">Pause</el-button><el-button link type="primary" @click="taskAction(row, 'resume')" v-if="row.state === 'PAUSED'">Resume</el-button><el-button link type="danger" @click="taskAction(row, 'cancel')" v-if="['RUNNING','PAUSED'].includes(row.state)">Cancel</el-button></template></ResourceManager></el-tab-pane>
      </el-tabs>
    </el-card>

    <!-- 轨迹内容通过文本插值或 pre 标签展示，绝不作为 HTML 执行。 -->
    <el-drawer v-model="traceVisible" :title="translateKey('Run {id} · execution trace', { id: selectedRun?.run_id || '' })" size="780px">
      <template v-if="trace">
        <div class="metric-strip"><div class="metric-box"><span>{{ t('State') }}</span><strong><StatusTag :value="trace.state" /></strong></div><div class="metric-box"><span>{{ t('Latency') }}</span><strong>{{ translateKey('{value} ms', { value: trace.cost_ms }) }}</strong></div><div class="metric-box"><span>{{ t('Iterations') }}</span><strong>{{ trace.iterations }}</strong></div></div>
        <el-descriptions :column="2" border><el-descriptions-item label="Application">{{ trace.app_id }}</el-descriptions-item><el-descriptions-item label="Model">{{ trace.model_code }}</el-descriptions-item><el-descriptions-item label="Prompt tokens">{{ trace.prompt_tokens }}</el-descriptions-item><el-descriptions-item label="Completion tokens">{{ trace.completion_tokens }}</el-descriptions-item><el-descriptions-item label="Trace ID">{{ trace.trace_id }}</el-descriptions-item><el-descriptions-item label="Session">{{ trace.session_id }}</el-descriptions-item></el-descriptions>
        <h3 class="section-title mt-24">{{ t('Input') }}</h3><div class="output-panel">{{ trace.input_text }}</div>
        <h3 class="section-title mt-24">{{ t('Output') }}</h3><div class="trace-output">{{ trace.output_text || t('No final output') }}</div>
        <!-- 步骤序号、耗时和输入/输出快照来自运行步骤表（seq、cost_ms、input_snapshot、output_snapshot）。 -->
        <h3 class="section-title mt-24">{{ t('Execution steps') }}</h3>
        <el-timeline>
          <el-timeline-item v-for="step in trace.steps" :key="step.step_id" :timestamp="translateKey('Step {step} · {cost} ms', { step: step.seq, cost: step.cost_ms })" :type="step.status === 'ERROR' ? 'danger' : 'primary'">
            <strong>{{ t(step.step_type) }}</strong><StatusTag :value="step.status" />
            <pre class="trace-pre">{{ step.output_snapshot || step.output_json || step.output_text || '' }}</pre>
          </el-timeline-item>
        </el-timeline>
      </template>
    </el-drawer>
  </div>
</template>

<script setup lang="ts">
/** 运行可观测性控制台，展示有上限的记录、工作流操作和运行轨迹。 */
import { computed, onMounted, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { useI18n } from 'vue-i18n'
import { Refresh } from '@element-plus/icons-vue'
import { api } from '../api/http'
import { translateKey } from '../i18n'
import PageHeader from '../components/PageHeader.vue'
import StatusTag from '../components/StatusTag.vue'
import ResourceManager from '../components/ResourceManager.vue'

const { t } = useI18n()

// 每个通用标签挂载独立的只读 ResourceManager，并单独加载数据。
const tab = ref('runs')
const runs = ref<any[]>([])
const selectedRun = ref<any>(null)
const trace = ref<any>(null)
const traceVisible = ref(false)
// 成功率只按已加载运行页计算，不代表全部历史运行。
const successRate = computed(() => runs.value.length ? Math.round(runs.value.filter(run => run.state === 'SUCCESS').length / runs.value.length * 100) : 0)
// 求和前将 SQL 数字字符串转换为 Number，避免发生字符串拼接。
const tokens = computed(() => runs.value.reduce((sum, run) => sum + Number(run.prompt_tokens || 0) + Number(run.completion_tokens || 0), 0))
/** 缩写大额 Token 总数用于展示，不修改源数据。 */
function compact(value: number) { return value >= 1000000 ? `${(value / 1000000).toFixed(1)}M` : value >= 1000 ? `${(value / 1000).toFixed(1)}K` : String(value) }
// 列配置为较宽 ID 保留固定宽度，同时允许重要文本列自适应伸展。
const runColumns = [{ prop:'run_id', label:'Run ID', width:170 }, { prop:'app_id', label:'App', width:90 }, { prop:'state', label:'State', width:110 }, { prop:'model_code', label:'Model', width:140 }, { prop:'prompt_tokens', label:'Prompt', width:90 }, { prop:'completion_tokens', label:'Output', width:90 }, { prop:'cost_ms', label:'Latency', width:100 }, { prop:'start_time', label:'Started', width:180 }]
const sessionColumns = [{ prop:'session_id', label:'Session', width:170 }, { prop:'title', label:'Title', minWidth:190 }, { prop:'app_id', label:'App', width:90 }, { prop:'user_id', label:'User', width:100 }, { prop:'msg_count', label:'Messages', width:100 }, { prop:'last_active_time', label:'Last active', width:180 }]
const messageColumns = [{ prop:'msg_id', label:'Message', width:170 }, { prop:'session_id', label:'Session', width:170 }, { prop:'role', label:'Role', width:110 }, { prop:'content', label:'Content', minWidth:320 }, { prop:'token_count', label:'Tokens', width:90 }, { prop:'feedback', label:'Feedback', width:90 }]
const toolColumns = [{ prop:'tool_code', label:'Tool', minWidth:170 }, { prop:'run_id', label:'Run', width:170 }, { prop:'status', label:'Status', width:110 }, { prop:'cost_ms', label:'Latency', width:100 }, { prop:'retry_count', label:'Retries', width:90 }, { prop:'create_time', label:'Time', width:180 }]
const usageColumns = [{ prop:'usage_id', label:'Usage', width:170 }, { prop:'app_id', label:'App', width:90 }, { prop:'model_code', label:'Model', width:140 }, { prop:'prompt_tokens', label:'Prompt', width:100 }, { prop:'completion_tokens', label:'Output', width:100 }, { prop:'cost_amount', label:'Cost', width:100 }, { prop:'stat_date', label:'Date', width:130 }]
const workflowColumns = [{ prop:'task_id', label:'Task', width:170 }, { prop:'task_type', label:'Type', width:170 }, { prop:'state', label:'State', width:130 }, { prop:'progress', label:'Progress', width:110 }, { prop:'done_items', label:'Done', width:90 }, { prop:'failed_items', label:'Failed', width:90 }, { prop:'total_items', label:'Total', width:90 }]
/** 加载数量有上限的运行页用于摘要指标；详细表格由 ResourceManager 加载。 */
async function loadStats() { const result = await api.get('/api/v1/resources/runs', { page:1, size:500 }); runs.value = result.records || [] }
/** 刷新摘要指标并提示完成，不重新加载每个通用标签页。 */
async function refresh() { await loadStats(); ElMessage.success(t('Runtime metrics refreshed')) }
/** 立即打开轨迹抽屉，再从已授权的详情接口填充数据。 */
async function openRun(row: any) { selectedRun.value = row; traceVisible.value = true; try { trace.value = await api.get(`/api/v1/agent/runs/${row.run_id}`) } catch (error: any) { ElMessage.error(error.message) } }
/** 发送协作式工作流命令；用户可刷新表格查看最新状态。 */
async function taskAction(row: any, action: string) { try { await api.post(`/api/v1/workflows/${row.task_id}/${action}`, {}); const messages: Record<string, string> = { pause:'Task paused', resume:'Task resumed', cancel:'Task cancelled' }; const message = messages[action] || 'Task updated'; ElMessage.success(t(message)) } catch (error: any) { ElMessage.error(error.message) } }
// 进入页面时加载摘要指标；各记录列表在对应标签渲染时加载。
onMounted(loadStats)
</script>
