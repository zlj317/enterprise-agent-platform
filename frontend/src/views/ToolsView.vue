<template>
  <!--
    MCP 与工具治理控制台。服务发现和工具调用均请求后端接口，
    由服务端统一执行权限、Schema、超时、限流和熔断策略。
  -->
  <div>
    <PageHeader title="MCP & tools" subtitle="Connect MCP servers, govern tool schemas, bind capabilities to Agents, and test invocations.">
      <template #actions><el-button :icon="Refresh" @click="refreshActive">Refresh</el-button></template>
    </PageHeader>

    <!-- 汇总指标来自有数量上限的服务器和工具目录，用于选择器与概览展示。 -->
    <div class="metric-strip">
      <div class="metric-box"><span>MCP servers</span><strong>{{ servers.length }}</strong></div>
      <div class="metric-box"><span>Healthy servers</span><strong>{{ servers.filter(s => s.health_status === 'HEALTHY').length }}</strong></div>
      <div class="metric-box"><span>Registered tools</span><strong>{{ tools.length }}</strong></div>
    </div>

    <el-card class="tabs-card">
      <el-tabs v-model="tab">
        <!-- 除通用服务器增删改查外，还提供健康探测与服务发现操作。 -->
        <el-tab-pane label="MCP servers" name="servers">
          <ResourceManager ref="serverManager" resource="mcp-servers" id-key="server_id" :fields="serverFields" :columns="serverColumns">
            <template #actions="{ row }">
              <el-button link type="success" @click="checkHealth(row)">Health</el-button>
              <el-button link type="primary" @click="discover(row)">Discover</el-button>
            </template>
          </ResourceManager>
        </el-tab-pane>
        <!-- 工具审批状态、风险等级、Schema 和权限码均属于可编辑治理元数据。 -->
        <el-tab-pane label="Tool catalog" name="tools">
          <ResourceManager ref="toolManager" resource="tools" id-key="tool_id" :fields="toolFields" :columns="toolColumns">
            <template #actions="{ row }"><el-button link type="primary" @click="openInvocation(row)">Invoke</el-button></template>
            <template #health_status="{ row }"><StatusTag :value="row.health_status" /></template>
            <template #risk_level="{ row }"><el-tag :type="row.risk_level === 'HIGH' ? 'danger' : row.risk_level === 'LOW' ? 'success' : 'warning'" effect="plain" size="small">{{ row.risk_level }}</el-tag></template>
          </ResourceManager>
        </el-tab-pane>
        <!-- 应用工具绑定决定应用在运行时可请求哪些已批准工具。 -->
        <el-tab-pane label="Agent bindings" name="bindings">
          <ResourceManager resource="app-tools" id-key="id" :fields="bindingFields" :columns="bindingColumns">
            <template #enabled="{ row }"><StatusTag :value="row.enabled === 1 ? 'ACTIVE' : 'DISABLED'" /></template>
          </ResourceManager>
        </el-tab-pane>
        <!-- 历史调用记录是只读的审计与调试证据。 -->
        <el-tab-pane label="Invocation logs" name="logs">
          <ResourceManager resource="tool-logs" id-key="log_id" :editable="false" :deletable="false" :creatable="false" :columns="logColumns">
            <template #status="{ row }"><StatusTag :value="row.status" /></template>
          </ResourceManager>
        </el-tab-pane>
      </el-tabs>
    </el-card>

    <!-- 参数先在浏览器解析，再由后端完成权威校验和实际执行。 -->
    <el-card class="tabs-card mt-24">
      <div class="flex-between"><div><h3 style="margin:0">Tool invocation console</h3><span class="muted" style="font-size:12px">Validate permissions, schema, rate limits, and circuit-breaker behavior.</span></div><el-tag effect="plain">Governed execution</el-tag></div>
      <div class="form-grid mt-16">
        <el-form-item label="Tool"><el-select v-model="invocation.code" style="width:100%" @change="schemaChanged"><el-option v-for="tool in tools" :key="tool.tool_code" :label="toolOptionLabel(tool)" :value="tool.tool_code" /></el-select></el-form-item>
        <el-form-item label="Input arguments (JSON)"><el-input v-model="invocation.arguments" type="textarea" :rows="5" class="mono" /></el-form-item>
      </div>
      <div class="flex gap-8"><el-button type="primary" :loading="invoking" @click="invoke">Invoke tool</el-button><el-button @click="schemaChanged">Reset to schema</el-button></div>
      <div v-if="invocationResult" class="output-panel mt-16">{{ invocationResult }}</div>
    </el-card>

    <!-- 发现结果是服务端元数据；仅展示结果不会自动批准工具。 -->
    <el-drawer v-model="discoveryVisible" :title="translateKey('{server} · discovered tools', { server: selectedServer?.server_name || t('Server') })" size="620px">
      <el-table :data="discovered" stripe>
        <el-table-column prop="tool_code" label="Tool" min-width="180" />
        <el-table-column prop="tool_name" label="Name" min-width="160" />
        <el-table-column prop="risk_level" label="Risk" width="100" />
        <el-table-column prop="health_status" label="Health" width="110"><template #default="{ row }"><StatusTag :value="row.health_status" /></template></el-table-column>
      </el-table>
    </el-drawer>
  </div>
</template>

<script setup lang="ts">
/** MCP 服务器与工具管理、基于 Schema 生成示例参数，以及受治理的测试调用。 */
import { onMounted, reactive, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { useI18n } from 'vue-i18n'
import { Refresh } from '@element-plus/icons-vue'
import { api } from '../api/http'
import { translateKey } from '../i18n'
import PageHeader from '../components/PageHeader.vue'
import StatusTag from '../components/StatusTag.vue'
import ResourceManager from '../components/ResourceManager.vue'
import type { ResourceField } from '../components/ResourceManager.vue'

const { t } = useI18n()

// 通用资源管理器暴露 load()，使健康探测等业务操作后能刷新当前表格。
const tab = ref('servers')
const servers = ref<any[]>([])
const tools = ref<any[]>([])
const serverManager = ref<any>(null)
const toolManager = ref<any>(null)
const invoking = ref(false)
const invocationResult = ref('')
const discoveryVisible = ref(false)
const selectedServer = ref<any>(null)
const discovered = ref<any[]>([])
// 默认选择内置的只读安全工具，并预填合法 JSON，方便首次启动直接测试。
const invocation = reactive({ code:'rail.fault.query', arguments:'{\n  "benchId": "BENCH-A03"\n}' })
/** 工具名称与编码属于目录业务数据，仅缺失名称时使用界面文案。 */
function toolOptionLabel(tool: any) { return `${tool.tool_name || t('Tool')} · ${tool.tool_code}` }
// 传输与认证选项描述目标 MCP 服务支持的连接方式。
const serverFields: ResourceField[] = [
  { key:'server_name', label:'Server name' }, { key:'server_code', label:'Server code' },
  { key:'endpoint_url', label:'Endpoint URL' }, { key:'protocol', label:'Protocol', type:'select', options:['HTTP_SSE','STDIO','WEBSOCKET'].map(value => ({ label:value, value })) },
  { key:'auth_type', label:'Authentication', type:'select', options:['NONE','SIGNATURE','OAUTH2','MTLS'].map(value => ({ label:value, value })) },
  { key:'description', label:'Description', type:'textarea' }, { key:'status', label:'Enabled', type:'switch' }
]
const serverColumns = [{ prop:'server_name', label:'Server', minWidth:180 }, { prop:'server_code', label:'Code', width:150 }, { prop:'protocol', label:'Protocol', width:120 }, { prop:'auth_type', label:'Auth', width:110 }, { prop:'health_status', label:'Health', width:120 }, { prop:'tool_count', label:'Tools', width:80 }]
// 工具 Schema、权限、风险、幂等和执行边界均由服务端强制执行。
const toolFields: ResourceField[] = [
  { key:'tool_code', label:'Tool code' }, { key:'tool_name', label:'Tool name' }, { key:'server_id', label:'Server ID', type:'number' },
  { key:'method_name', label:'Method' }, { key:'description', label:'Description', type:'textarea' },
  { key:'schema_json', label:'JSON schema', type:'json' }, { key:'permission_code', label:'Permission code' },
  { key:'timeout_ms', label:'Timeout (ms)', type:'number', min:1000, max:60000 }, { key:'rate_limit_qps', label:'Rate limit QPS', type:'number', min:1 },
  { key:'risk_level', label:'Risk', type:'select', options:['READ','WRITE','HIGH'].map(value => ({ label:value, value })) },
  { key:'status', label:'Approval state', type:'select', options:['DRAFT','PENDING','APPROVED','ONLINE','DISABLED'].map(value => ({ label:value, value })) },
  { key:'idempotent_flag', label:'Idempotent', type:'switch' }
]
const toolColumns = [{ prop:'tool_name', label:'Tool', minWidth:180 }, { prop:'tool_code', label:'Code', minWidth:180 }, { prop:'risk_level', label:'Risk', width:100 }, { prop:'health_status', label:'Health', width:110 }, { prop:'invoke_count', label:'Invocations', width:110 }, { prop:'avg_cost_ms', label:'Avg ms', width:90 }]
// 应用与工具 ID 在 ResourceManager 中以字符串输入，以保留 Snowflake 精度。
const bindingFields: ResourceField[] = [{ key:'app_id', label:'Application ID', type:'number', min:1 }, { key:'tool_id', label:'Tool ID', type:'number', min:1 }, { key:'sort_no', label:'Sort order', type:'number' }, { key:'enabled', label:'Enabled', type:'switch' }]
const bindingColumns = [{ prop:'app_id', label:'Application ID', width:160 }, { prop:'tool_id', label:'Tool ID', width:150 }, { prop:'sort_no', label:'Order', width:90 }, { prop:'enabled', label:'Enabled', width:120 }]
const logColumns = [{ prop:'tool_code', label:'Tool', minWidth:180 }, { prop:'run_id', label:'Run ID', width:170 }, { prop:'status', label:'Status', width:110 }, { prop:'cost_ms', label:'Latency', width:100 }, { prop:'retry_count', label:'Retries', width:90 }, { prop:'create_time', label:'Time', width:180 }]
/** 并发加载服务器和工具目录，供概览卡片与调用选择器使用。 */
async function loadCounts() {
  const [s, t] = await Promise.all([api.get('/api/v1/resources/mcp-servers', { page:1, size:200 }), api.get('/api/v1/resources/tools', { page:1, size:500 })])
  servers.value = s.records || []; tools.value = t.records || []
}
/** 刷新当前可见的通用管理器和共享统计，不操作未激活的表格。 */
function refreshActive() { if (tab.value === 'servers') serverManager.value?.load(); if (tab.value === 'tools') toolManager.value?.load(); loadCounts() }
/** 调用后端健康探测接口，展示延迟，并刷新已持久化的健康元数据。 */
async function checkHealth(row: any) {
  try { const result = await api.post(`/api/v1/governance/mcp/servers/${row.server_id}/health`, {}); ElMessage.success(translateKey('{health} · {latency} ms', { health: t(result.health), latency: result.latencyMs })); await loadCounts(); serverManager.value?.load() }
  catch (error: any) { ElMessage.error(error.message) }
}
/** 向 MCP 服务器请求工具列表，并展示返回的受治理发现元数据。 */
async function discover(row: any) {
  try { selectedServer.value = row; discovered.value = await api.post(`/api/v1/governance/mcp/servers/${row.server_id}/discover`, {}); discoveryVisible.value = true; await loadCounts() }
  catch (error: any) { ElMessage.error(error.message) }
}
/** 选中目录工具，按 Schema 生成参数，并滚动到调用控制台。 */
function openInvocation(row: any) { invocation.code = row.tool_code; schemaChanged(); document.querySelector('.tabs-card.mt-24')?.scrollIntoView({ behavior:'smooth' }) }
/**
 * 根据 JSON Schema 属性生成保守的示例参数。
 * Schema 格式异常时退回空对象，避免阻断编辑器使用。
 */
function schemaChanged() {
  const tool = tools.value.find(item => item.tool_code === invocation.code)
  if (!tool) return
  try {
    // JDBC 可能将 JSON 返回为文本，而其他路径可能已经是对象。
    const schema = typeof tool.schema_json === 'string' ? JSON.parse(tool.schema_json) : tool.schema_json
    const args: Record<string, any> = {}
    // 示例值优先取首个枚举或按类型填充；必填与默认值语义仍由后端裁决。
    Object.entries(schema.properties || {}).forEach(([key, value]: any) => { args[key] = value.enum?.[0] ?? (value.type === 'integer' ? 1 : value.type === 'boolean' ? false : '') })
    invocation.arguments = JSON.stringify(args, null, 2)
  } catch { invocation.arguments = '{}' }
}
/** 在本地解析参数，再通过后端受治理的工具网关执行调用。 */
async function invoke() {
  invoking.value = true
  try { let args: any; try { args = JSON.parse(invocation.arguments) } catch { throw new Error(t('Arguments must be valid JSON')) }; const result = await api.post('/api/v1/governance/tools/invoke', { code:invocation.code, arguments:args }); invocationResult.value = JSON.stringify(result, null, 2) }
  catch (error: any) { invocationResult.value = error.message; ElMessage.error(error.message) } finally { invoking.value = false }
}
// 先加载目录；选中工具尚未就绪时 schemaChanged 安全地不执行任何操作。
onMounted(() => { loadCounts(); schemaChanged() })
</script>
