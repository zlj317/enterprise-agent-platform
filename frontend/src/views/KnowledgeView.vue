<template>
  <!--
    可运行 RAG 基线版本的知识库操作。解析、分块和词法检索在本地实现；
    真正的 Embedding 与向量数据库服务仍属于后续建设工作。
  -->
  <div>
    <PageHeader title="Knowledge & RAG" subtitle="Build governed knowledge collections, monitor document parsing, and inspect hybrid retrieval.">
      <template #actions>
        <!-- 隐藏的原生文件输入提供 multipart 文件；最终校验仍由服务端执行。 -->
        <input ref="fileInput" type="file" multiple hidden accept=".pdf,.docx,.xlsx,.txt,.md,.csv" @change="uploadFiles" />
        <el-button :icon="Upload" :disabled="!selectedDataset" :loading="uploading" @click="fileInput?.click()">Upload documents</el-button>
        <el-button type="primary" :icon="Plus" @click="datasetEditor = true">New dataset</el-button>
      </template>
    </PageHeader>

    <div class="kb-layout">
      <!-- 所选知识库限定下方文档、分块、任务和检索请求的数据范围。 -->
      <aside>
        <div class="flex-between" style="margin-bottom:12px"><strong>Knowledge bases</strong><el-tag size="small" effect="plain">{{ datasets.length }}</el-tag></div>
        <div v-loading="loading" class="dataset-list">
          <!-- 后端以字符串序列化大 ID，前端比较时也统一按字符串处理。 -->
          <div v-for="dataset in datasets" :key="dataset.dataset_id" class="dataset-card" :class="{ active: String(dataset.dataset_id) === String(selectedDataset?.dataset_id) }" @click="selectDataset(dataset)">
            <div class="flex-between"><span class="dataset-name">{{ dataset.name }}</span><StatusTag :value="dataset.status === 1 ? 'ACTIVE' : 'DISABLED'" /></div>
            <div class="dataset-desc">{{ dataset.description || 'No description' }}</div>
            <div class="dataset-meta"><span>{{ dataset.doc_count }} docs</span><span>{{ dataset.chunk_count }} chunks</span><span>{{ dataset.visibility }}</span></div>
            <el-progress :percentage="datasetProgress(dataset)" :show-text="false" :stroke-width="4" class="mt-16" />
          </div>
          <div v-if="!datasets.length" class="empty-state">Create a knowledge base to get started.</div>
        </div>
      </aside>

      <section v-if="selectedDataset">
        <!-- 工作流操作展示后端支持的协作式暂停、恢复和取消状态。 -->
        <div v-if="activeTask" class="task-progress mb-18">
          <div class="flex-between">
            <div><strong>Document processing</strong><div class="muted" style="font-size:11px;margin-top:4px">{{ taskLabel(activeTask) }}</div></div>
            <StatusTag :value="activeTask.state" />
          </div>
          <el-progress :percentage="activeTask.progress" :status="activeTask.state === 'FAILED' ? 'exception' : activeTask.state === 'SUCCESS' ? 'success' : undefined" class="mt-16" />
          <div class="flex gap-8 mt-16">
            <el-button v-if="activeTask.state === 'RUNNING'" size="small" @click="taskAction('pause')">Pause</el-button>
            <el-button v-if="activeTask.state === 'PAUSED'" size="small" type="primary" @click="taskAction('resume')">Resume</el-button>
            <el-button v-if="['RUNNING','PAUSED'].includes(activeTask.state)" size="small" type="danger" plain @click="taskAction('cancel')">Cancel</el-button>
          </div>
        </div>

        <el-card class="tabs-card">
          <div class="flex-between mb-18">
            <div><h2 style="margin:0">{{ selectedDataset.name }}</h2><p class="muted" style="margin:6px 0 0;font-size:12px">{{ selectedDataset.dataset_code }} · {{ selectedDataset.embedding_model }} · {{ translateKey(selectedDataset.chunk_strategy) }}</p></div>
            <el-button text type="danger" @click="deleteDataset">Delete dataset</el-button>
          </div>
          <el-tabs v-model="tab">
            <el-tab-pane label="Documents" name="documents">
              <div class="toolbar"><div class="muted" style="font-size:12px">Parsed documents and review state</div><el-button :icon="Refresh" @click="loadDocuments">Refresh</el-button></div>
              <el-table v-loading="documentsLoading" :data="documents" stripe>
                <el-table-column prop="file_name" label="Document" min-width="240" show-overflow-tooltip />
                <el-table-column prop="file_type" label="Format" width="90" />
                <el-table-column label="Size" width="100"><template #default="{ row }">{{ formatBytes(row.file_size) }}</template></el-table-column>
                <el-table-column label="Parsing" width="140"><template #default="{ row }"><StatusTag :value="row.parse_status" /></template></el-table-column>
                <el-table-column prop="chunk_count" label="Chunks" width="90" />
                <el-table-column prop="review_status" label="Review" width="120" />
                <el-table-column label="Actions" width="120"><template #default="{ row }"><el-button link type="primary" @click="preview(row)">Preview</el-button></template></el-table-column>
              </el-table>
            </el-tab-pane>
            <!-- 向量 ID 仅为基线引用；当前未连接生产向量数据库。 -->
            <el-tab-pane label="Chunks" name="chunks">
              <div class="toolbar"><div class="muted" style="font-size:12px">Up to 200 chunks with vector references</div><el-button :icon="Refresh" @click="loadChunks">Refresh</el-button></div>
              <div v-loading="chunksLoading">
                <div v-for="chunk in chunks" :key="chunk.chunk_id" class="search-result">
                  <div class="search-result-head"><strong>{{ chunk.section || 'Document chunk' }}</strong><span class="muted">{{ chunkMeta(chunk) }}</span></div>
                  <p>{{ chunk.content }}</p><div class="muted mono" style="font-size:10px;margin-top:8px">{{ chunk.vector_id }}</div>
                </div>
                <div v-if="!chunks.length" class="empty-state">No chunks available</div>
              </div>
            </el-tab-pane>
            <!--
              检索演练使用词法评分，并可选择调用侧服务重排。
              此处召回率、精确率和延迟是演示常量，并非真实质量测量结果。
            -->
            <el-tab-pane label="Retrieval playground" name="search">
              <div class="toolbar">
                <el-input v-model="searchQuestion" placeholder="Test a retrieval query" @keyup.enter="runSearch" />
                <el-input-number v-model="topK" :min="1" :max="10" />
                <el-switch v-model="rerank" active-text="Rerank" />
                <el-button type="primary" :loading="searching" @click="runSearch">Search</el-button>
              </div>
              <div v-if="retrieval">
                <div class="metric-strip">
                  <div class="metric-box"><span>Recall</span><strong>{{ percent(retrieval.metrics?.recall) }}</strong></div>
                  <div class="metric-box"><span>Precision</span><strong>{{ percent(retrieval.metrics?.precision) }}</strong></div>
                  <div class="metric-box"><span>Latency</span><strong>{{ retrieval.metrics?.latencyMs }} ms</strong></div>
                </div>
                <div v-for="(result, index) in retrieval.results" :key="index" class="search-result">
                  <div class="search-result-head"><strong>[{{ Number(index) + 1 }}] {{ result.document }}</strong><span class="muted">{{ translateKey('Page {page}', { page: result.page }) }}</span></div>
                  <p>{{ result.content }}</p>
                  <!-- 评分标签保持目标 API 结构，尽管当前底层仍是词法检索基线。 -->
                  <div class="score-bars"><span>Vector {{ result.vectorScore }}</span><span>BM25 {{ result.bm25Score }}</span><span>Fused {{ result.fusedScore }}</span><span>Rerank {{ result.rerankScore }}</span></div>
                </div>
              </div>
              <div v-else class="empty-state">Run a query to inspect retrieval quality.</div>
            </el-tab-pane>
          </el-tabs>
        </el-card>
      </section>
      <el-card v-else class="table-card"><div class="empty-state"><el-icon :size="38"><Collection /></el-icon><h3>Select a knowledge base</h3><p>Upload documents and test retrieval quality.</p></div></el-card>
    </div>

    <!-- 知识库配置描述目标检索行为；基线实现可能采用简化逻辑。 -->
    <el-dialog v-model="datasetEditor" title="New knowledge base" width="620px">
      <el-form label-position="top" :model="datasetForm">
        <div class="form-grid">
          <el-form-item label="Name"><el-input v-model="datasetForm.name" /></el-form-item>
          <el-form-item label="Code"><el-input v-model="datasetForm.dataset_code" placeholder="Unique code" /></el-form-item>
          <el-form-item label="Embedding model"><el-select v-model="datasetForm.embedding_model" style="width:100%"><el-option label="bge-m3" value="bge-m3" /><el-option label="text-embedding-3-large" value="text-embedding-3-large" /></el-select></el-form-item>
          <el-form-item label="Visibility"><el-select v-model="datasetForm.visibility" style="width:100%"><el-option label="Tenant" value="TENANT" /><el-option label="Organization" value="ORG" /><el-option label="Private" value="PRIVATE" /></el-select></el-form-item>
          <el-form-item label="Chunk strategy"><el-select v-model="datasetForm.chunk_strategy" style="width:100%"><el-option label="Parent-child" value="PARENT_CHILD" /><el-option label="Heading" value="HEADING" /><el-option label="Fixed size" value="FIXED" /></el-select></el-form-item>
          <el-form-item label="Chunk size"><el-input-number v-model="datasetForm.chunk_size" :min="100" :max="2000" /></el-form-item>
          <el-form-item label="Overlap"><el-input-number v-model="datasetForm.overlap" :min="0" :max="500" /></el-form-item>
          <el-form-item label="Top K"><el-input-number v-model="datasetForm.top_k" :min="1" :max="20" /></el-form-item>
          <el-form-item label="Description" class="span-2"><el-input v-model="datasetForm.description" type="textarea" :rows="3" /></el-form-item>
        </div>
      </el-form>
      <template #footer><el-button @click="datasetEditor=false">Cancel</el-button><el-button type="primary" :loading="saving" @click="createDataset">Create dataset</el-button></template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
/**
 * 知识与 RAG 管理页面。
 *
 * 文档处理是异步流程：上传返回任务 ID，浏览器轮询工作流详情，
 * 任务进入终态后刷新有数量上限的文档和分块列表。签名预览 URL 按需申请，
 * 并由服务端控制过期时间。
 */
import { computed, onBeforeUnmount, onMounted, reactive, ref, watch } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { useI18n } from 'vue-i18n'
import { Collection, Plus, Refresh, Upload } from '@element-plus/icons-vue'
import { api } from '../api/http'
import { translateKey } from '../i18n'
import PageHeader from '../components/PageHeader.vue'
import StatusTag from '../components/StatusTag.vue'

const { t } = useI18n()

// 所选知识库是所有子资源和后台轮询任务的父级作用域。
const datasets = ref<any[]>([])
const selectedDataset = ref<any>(null)
const documents = ref<any[]>([])
const chunks = ref<any[]>([])
// 切换知识库时清空检索结果，避免展示上一个知识库的过期评分。
const retrieval = ref<any>(null)
const activeTask = ref<any>(null)
// 保留原生文件输入引用，使样式化按钮能打开选择器并重置文件。
const fileInput = ref<HTMLInputElement>()
// 独立加载标志避免表格、上传、检索和弹窗的加载状态相互覆盖。
const loading = ref(false)
const uploading = ref(false)
const documentsLoading = ref(false)
const chunksLoading = ref(false)
const searching = ref(false)
const saving = ref(false)
const datasetEditor = ref(false)
const tab = ref('documents')
// 预置铁路领域查询；用户尚未编辑时随界面语言同步，编辑后则保留输入。
const defaultQuery = computed(() => t('Pantograph pre-lift safety checks'))
const searchQuestion = ref(defaultQuery.value)
watch(defaultQuery, value => {
  if (['Pantograph pre-lift safety checks', '受电弓升弓前的安全检查'].includes(searchQuestion.value)) searchQuestion.value = value
})
const topK = ref(5)
const rerank = ref(true)
// 同一时间只允许一个轮询循环；切换知识库或任务终态时清除旧循环。
let pollTimer: ReturnType<typeof setInterval> | null = null
// 默认值对齐目标配置，但不表示当前已经执行真实 Embedding。
const datasetForm = reactive<Record<string, any>>({ name:'', dataset_code:'', description:'', visibility:'TENANT', embedding_model:'bge-m3', chunk_strategy:'PARENT_CHILD', chunk_size:300, overlap:50, top_k:5, threshold:0.3, hybrid_weight:0.7, status:1 })
// 仅当前知识库文档参与可见完成率计算。
const readyDocuments = computed(() => documents.value.filter(doc => doc.parse_status === 'READY').length)
/** 计算所选知识库进度；未选中卡片保持为零。 */
function datasetProgress(dataset: any) {
  if (String(dataset.dataset_id) !== String(selectedDataset.value?.dataset_id)) return 0
  return dataset.doc_count ? Math.round(readyDocuments.value / dataset.doc_count * 100) : 0
}
/** 将字节数格式化为紧凑表格文本；小文件至少显示 1 KB。 */
function formatBytes(value: any) { const n = Number(value || 0); return n > 1024 * 1024 ? `${(n / 1024 / 1024).toFixed(1)} MB` : `${Math.max(1, Math.round(n / 1024))} KB` }
/** 将跨多个 Vue 文本节点的任务与分块信息合并为完整可翻译模板。 */
function taskLabel(task: any) { return translateKey('Task {id} · {done}/{total} complete', { id: task.task_id, done: task.done_items, total: task.total_items }) }
function chunkMeta(chunk: any) { return translateKey('Page {page} · {tokens} tokens', { page: chunk.page_no || '—', tokens: chunk.token_count }) }
/** 将 API 返回的小数评分转换为整数百分比。 */
function percent(value: any) { return `${Math.round(Number(value || 0) * 100)}%` }
/** 重新加载数量有上限的知识库列表，并尽可能保留当前选择。 */
async function load() {
  loading.value = true
  try {
    const result = await api.get('/api/v1/resources/datasets', { page: 1, size: 200 })
    datasets.value = result.records || []
    if (selectedDataset.value) selectedDataset.value = datasets.value.find(item => String(item.dataset_id) === String(selectedDataset.value?.dataset_id)) || null
    if (!selectedDataset.value && datasets.value.length) await selectDataset(datasets.value[0])
  } catch (error: any) { ElMessage.error(error.message) } finally { loading.value = false }
}
/** 切换作用域，丢弃过期任务和结果，停止旧轮询后再加载子资源。 */
async function selectDataset(dataset: any) {
  selectedDataset.value = dataset
  retrieval.value = null
  activeTask.value = null
  if (pollTimer) clearInterval(pollTimer)
  await Promise.all([loadDocuments(), loadChunks()])
}
/**
 * 加载文档；若 API 报告解析任务尚未结束，则恢复轮询。
 * 真实工作流状态和租户归属始终由服务端裁决。
 */
async function loadDocuments() {
  if (!selectedDataset.value) return
  documentsLoading.value = true
  try {
    const result = await api.get(`/api/v1/kb/datasets/${selectedDataset.value.dataset_id}/documents`, { page: 1, size: 200 })
    documents.value = result.records || []
    // 工作流详情返回前，将中间解析状态映射为临时 RUNNING 任务用于展示。
    const running = documents.value.find(doc => doc.task_id && ['PENDING','PARSING','PARSED','INDEXING'].includes(doc.parse_status))
    if (running) { activeTask.value = { task_id: running.task_id, state:'RUNNING', progress:0, done_items:0, total_items:documents.value.length }; startPolling(running.task_id) }
  } catch (error: any) { ElMessage.error(error.message) } finally { documentsLoading.value = false }
}
/** 加载当前知识库数量有上限的分块预览。 */
async function loadChunks() {
  if (!selectedDataset.value) return
  chunksLoading.value = true
  try { chunks.value = await api.get(`/api/v1/kb/datasets/${selectedDataset.value.dataset_id}/chunks`) } catch (error: any) { ElMessage.error(error.message) } finally { chunksLoading.value = false }
}
/** 构造 multipart 请求，启动任务轮询，并确保最终重置文件选择器。 */
async function uploadFiles(event: Event) {
  const input = event.target as HTMLInputElement
  if (!input.files?.length || !selectedDataset.value) return
  const form = new FormData()
  Array.from(input.files).forEach(file => form.append('files', file))
  uploading.value = true
  try {
    const result = await api.upload(`/api/v1/kb/datasets/${selectedDataset.value.dataset_id}/documents`, form)
    activeTask.value = { task_id: result.taskId, state:'RUNNING', progress:0, done_items:0, total_items:result.documents.length }
    startPolling(result.taskId)
    ElMessage.success(translateKey('{count} documents queued', { count: result.documents.length }))
    await loadDocuments()
  } catch (error: any) { ElMessage.error(error.message) } finally { uploading.value = false; input.value = '' }
}
/**
 * 每 1.2 秒轮询一次工作流详情。短暂网络故障不会终止进度跟踪；
 * 任务进入终态后执行一次最终刷新。
 */
function startPolling(taskId: string | number) {
  if (pollTimer) clearInterval(pollTimer)
  pollTimer = setInterval(async () => {
    try {
      const task = await api.get(`/api/v1/workflows/${taskId}`)
      activeTask.value = task
      // 先停止轮询再刷新，避免终态刷新周期重叠执行。
      if (['SUCCESS','PARTIAL_SUCCESS','FAILED','CANCELLED'].includes(task.state)) {
        if (pollTimer) clearInterval(pollTimer)
        pollTimer = null
        await Promise.all([loadDocuments(), loadChunks(), load()])
      }
    } catch { /* 短暂轮询异常留待下一轮重试 */ }
  }, 1200)
}
/** 发送协作式工作流命令；仅在恢复任务时重新启动轮询。 */
async function taskAction(action: string) {
  if (!activeTask.value) return
  try {
    activeTask.value = await api.post(`/api/v1/workflows/${activeTask.value.task_id}/${action}`, {})
    ElMessage.success(t({ pause: 'Task paused', resume: 'Task resumed', cancel: 'Task cancelled' }[action] || 'Task updated'))
    if (action === 'resume') startPolling(activeTask.value.task_id)
  } catch (error: any) { ElMessage.error(error.message) }
}
/** 仅查询所选知识库，并可选择请求 Python 侧服务执行词法重排。 */
async function runSearch() {
  searching.value = true
  try {
    retrieval.value = await api.post('/api/v1/kb/search', { question: searchQuestion.value, datasetIds: [selectedDataset.value.dataset_id], topK: topK.value, rerank: rerank.value })
  } catch (error: any) { ElMessage.error(error.message) } finally { searching.value = false }
}
/** 创建知识库元数据；确定性集合名称保持目标 API 结构一致。 */
async function createDataset() {
  saving.value = true
  try {
    const dataset = await api.post('/api/v1/resources/datasets', { ...datasetForm, vector_collection: `kb_${datasetForm.dataset_code.toLowerCase()}_v1`, version:1, doc_count:0, chunk_count:0 })
    datasetEditor.value = false
    ElMessage.success(t('Knowledge base created'))
    await load()
    await selectDataset(dataset)
  } catch (error: any) { ElMessage.error(error.message) } finally { saving.value = false }
}
/** 确认删除知识库，并由后端清理受治理的子资源。 */
async function deleteDataset() {
  try {
    await ElMessageBox.confirm(t('Delete this dataset and all associated documents, chunks, vectors, and cache?'), t('Confirm deletion'), { type: 'warning' })
    await api.del(`/api/v1/kb/datasets/${selectedDataset.value.dataset_id}`)
    selectedDataset.value = null
    activeTask.value = null
    await load()
  } catch (error: any) { if (error !== 'cancel') ElMessage.error(error.message) }
}
/**
 * 申请短期签名 URL，避免暴露永久存储路径。
 * 浏览器打开预览标签页时，noopener 可阻止新页面访问 opener。
 */
async function preview(document: any) {
  try {
    const result = await api.get(`/api/v1/kb/files/${document.doc_id}/preview-url`)
    window.open(result.url, '_blank', 'noopener')
  } catch (error: any) { ElMessage.error(error.message) }
}
// 首次加载知识库后，自动选择首个可用知识库。
onMounted(load)
// 离开页面时清除定时器并停止后台轮询。
onBeforeUnmount(() => { if (pollTimer) clearInterval(pollTimer) })
</script>
