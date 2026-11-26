<template>
  <!--
    用户级长期记忆管理。基线召回接口使用词法评分，而非生产 Embedding 索引；
    后端归属校验仍是不可省略的安全要求。
  -->
  <div>
    <PageHeader title="Memory center" subtitle="Inspect long-term facts and preferences, test recall, and control retention per user.">
      <template #actions>
        <el-button :icon="Refresh" @click="load">Refresh</el-button>
        <el-button v-if="canManage" type="primary" :icon="Plus" @click="openCreate">Add memory</el-button>
      </template>
    </PageHeader>

    <div class="stats-grid">
      <div class="stat-card"><div class="stat-label">Active memories</div><div class="stat-value">{{ summary.total || 0 }}</div><div class="stat-foot">For the signed-in user</div></div>
      <div v-for="item in summary.byType || []" :key="item.memory_type" class="stat-card" style="--stat-color:var(--info)"><div class="stat-label">{{ item.memory_type }}</div><div class="stat-value">{{ item.count }}</div><div class="stat-foot">Persisted knowledge</div></div>
    </div>

    <div class="memory-layout">
      <el-card class="tabs-card memory-search-card">
        <!-- 界面文案描述目标能力；当前召回仍是按应用和用户隔离的词法检索。 -->
        <div class="flex-between"><div><h3 style="margin:0">Semantic recall test</h3><span class="muted" style="font-size:12px">Check which memories are selected for a question.</span></div><el-icon :size="24"><Search /></el-icon></div>
        <el-input v-model="searchQuery" type="textarea" :rows="3" class="mt-16" :placeholder="t('e.g., Which benches and troubleshooting preferences do I usually use?')" @keyup.ctrl.enter="search" />
        <div class="flex-between mt-16"><el-select v-model="appFilter" clearable placeholder="All applications" style="width:200px"><el-option v-for="app in apps" :key="app.app_id" :label="app.app_name" :value="app.app_id" /></el-select><el-button type="primary" :loading="searching" @click="search">Test recall</el-button></div>
        <div v-if="searchCompleted && !searchResults.length" class="empty-state mt-16">{{ t('No matching memories found') }}</div>
        <div v-if="searchResults.length" class="mt-16">
          <div v-for="result in searchResults" :key="result.memory_id" class="memory-result">
            <div class="flex-between"><StatusTag :value="result.memory_type" /><span class="muted">{{ translateKey('Score {score}', { score: percent(result.score) }) }}</span></div>
            <p>{{ result.content }}</p>
          </div>
        </div>
      </el-card>

      <el-card class="tabs-card">
        <div class="toolbar">
          <div class="toolbar-left"><el-input v-model="keyword" class="search-input" placeholder="Search stored memories" :prefix-icon="Search" /><el-select v-model="typeFilter" clearable placeholder="All types"><el-option v-for="type in types" :key="type" :label="type" :value="type" /></el-select></div>
          <div class="toolbar-right"><el-button v-if="canManage" type="danger" plain @click="clearMemories">Clear current scope</el-button></div>
        </div>
        <!-- 服务端分页负责作用域和类型筛选；关键词只过滤当前已加载页。 -->
        <el-table v-loading="loading" :data="filteredMemories" stripe @row-dblclick="openEdit">
          <el-table-column prop="memory_type" label="Type" width="130"><template #default="{ row }"><StatusTag :value="row.memory_type" /></template></el-table-column>
          <el-table-column prop="content" label="Memory" min-width="330" show-overflow-tooltip />
          <!-- 重要度以 0 到 1 的小数存储，并转换为百分比展示。 -->
          <el-table-column label="Importance" width="150"><template #default="{ row }"><el-progress :percentage="Math.round(row.importance * 100)" :stroke-width="6" :color="row.importance > 0.8 ? 'var(--primary)' : 'var(--info)'" /></template></el-table-column>
          <el-table-column prop="hit_count" label="Hits" width="80" />
          <el-table-column prop="last_hit_time" label="Last recalled" width="170" />
          <el-table-column label="Actions" width="90"><template #default="{ row }"><el-button v-if="canManage" link type="danger" @click="remove(row)">Delete</el-button></template></el-table-column>
        </el-table>
        <div class="pager"><el-pagination v-model:current-page="page" v-model:page-size="pageSize" :total="total" layout="total, sizes, prev, pager, next" @current-change="loadMemories" @size-change="loadMemories" /></div>
      </el-card>
    </div>

    <!-- 过期时间仅在新建时填写；编辑时保留服务端已有的留存设置。 -->
    <el-dialog v-model="editorVisible" :title="editing ? 'Edit memory' : 'Add memory'" width="600px">
      <el-form label-position="top" :model="form">
        <el-form-item label="Application"><el-select v-model="form.appId" clearable style="width:100%"><el-option v-for="app in apps" :key="app.app_id" :label="app.app_name" :value="app.app_id" /></el-select></el-form-item>
        <el-form-item label="Type"><el-select v-model="form.type" style="width:100%"><el-option v-for="type in types" :key="type" :label="type" :value="type" /></el-select></el-form-item>
        <el-form-item label="Content"><el-input v-model="form.content" type="textarea" :rows="5" /></el-form-item>
        <el-form-item label="Importance"><el-slider v-model="form.importance" :min="0" :max="1" :step="0.05" show-input /></el-form-item>
        <el-form-item v-if="!editing" label="Expires after (days)"><el-input-number v-model="form.expiresInDays" :min="1" :max="3650" placeholder="Never" /></el-form-item>
      </el-form>
      <template #footer><el-button @click="editorVisible=false">Cancel</el-button><el-button type="primary" @click="save">{{ editing ? 'Update memory' : 'Save memory' }}</el-button></template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
/** 记忆目录、词法召回演练和受权限控制的增删改查界面。 */
import { computed, onMounted, reactive, ref, watch } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { useI18n } from 'vue-i18n'
import { Plus, Refresh, Search } from '@element-plus/icons-vue'
import { api } from '../api/http'
import { translateKey } from '../i18n'
import { useAuthStore } from '../stores/auth'
import PageHeader from '../components/PageHeader.vue'
import StatusTag from '../components/StatusTag.vue'

const { t } = useI18n()

// 缓存权限只控制按钮显隐；每次数据变更仍由 API 执行授权。
const auth = useAuthStore()
const apps = ref<any[]>([])
const memories = ref<any[]>([])
const summary = ref<any>({ total:0, byType:[] })
const searchResults = ref<any[]>([])
// 区分尚未搜索与搜索完成但无命中，避免空白区域被误解为请求未执行。
const searchCompleted = ref(false)
// 预置查询用于演示记忆召回；未编辑时随界面语言同步。
const defaultQuery = computed(() => t('Which benches and troubleshooting preferences do I usually use?'))
const searchQuery = ref(defaultQuery.value)
watch(defaultQuery, value => {
  if (['Which benches and troubleshooting preferences do I usually use?', '我常用的台架和排查偏好是什么？'].includes(searchQuery.value)) searchQuery.value = value
})
const appFilter = ref<any>()
const typeFilter = ref('')
const keyword = ref('')
// 支持的记忆分类与后端接口契约保持一致。
const types = ['PROFILE','FACT','PREFERENCE','SUMMARY']
const loading = ref(false)
const searching = ref(false)
const page = ref(1)
const pageSize = ref(20)
const total = ref(0)
const editorVisible = ref(false)
const editing = ref(false)
const selectedMemoryId = ref<any>(null)
const form = reactive<Record<string, any>>({})
// 演示版本使用 memory:clear 作为新建、编辑、删除和清空的管理能力。
const canManage = computed(() => auth.hasPermission('memory:clear'))
// 搜索只处理当前页记录，不会查询其他用户或不可见数据。
const filteredMemories = computed(() => memories.value.filter(item => !keyword.value || String(item.content).toLowerCase().includes(keyword.value.toLowerCase())))
/** 将词法相似度评分转换为展示百分比。 */
function percent(value: any) { return `${Math.round(Number(value || 0) * 100)}%` }
/** 先加载应用选项和当前用户摘要，再请求首屏记忆列表。 */
async function load() {
  const [appResult, summaryResult] = await Promise.all([api.get('/api/v1/resources/apps', { page:1, size:200 }), api.get('/api/v1/memory/summary')])
  apps.value = appResult.records || []; summary.value = summaryResult
  await loadMemories()
}
/** 按所选应用和类型作用域获取服务端分页列表。 */
async function loadMemories() {
  loading.value = true
  try { const result = await api.get('/api/v1/memory', { appId:appFilter.value, type:typeFilter.value, page:page.value, size:pageSize.value }); memories.value = result.records || []; total.value = result.total || 0 }
  catch (error: any) { ElMessage.error(error.message) } finally { loading.value = false }
}
/** 询问后端对于测试问题会召回哪些作用域内记忆。 */
async function search() {
  searching.value = true
  searchCompleted.value = false
  try {
    searchResults.value = await api.get('/api/v1/memory/search', { query:searchQuery.value, appId:appFilter.value, topK:5 })
    searchCompleted.value = true
  }
  catch (error: any) { ElMessage.error(error.message) } finally { searching.value = false }
}
/** 清除表单旧键，并为新记忆应用安全默认值。 */
function resetForm() { Object.keys(form).forEach(key => delete form[key]); Object.assign(form, { appId:appFilter.value, type:'FACT', content:'', importance:0.7, expiresInDays:undefined }) }
/** 打开新建表单；存在应用筛选时自动关联该应用。 */
function openCreate() { editing.value = false; selectedMemoryId.value = null; resetForm(); editorVisible.value = true }
/** 将已有记忆复制到编辑器，并将记录 ID 保留在表单之外。 */
function openEdit(row: any) {
  editing.value = true
  selectedMemoryId.value = row.memory_id
  Object.assign(form, { appId:row.app_id, type:row.memory_type, content:row.content, importance:row.importance })
  editorVisible.value = true
}
/** 创建或更新记忆后，从服务端刷新摘要和分页数据。 */
async function save() {
  try {
    if (editing.value) await api.put(`/api/v1/memory/${selectedMemoryId.value}`, { appId:form.appId, type:form.type, content:form.content, importance:form.importance })
    else await api.post('/api/v1/memory', { ...form })
    ElMessage.success(editing.value ? t('Memory updated') : t('Memory created'))
    editorVisible.value = false
    await load()
  }
  catch (error: any) { ElMessage.error(error.message) }
}
/** 确认删除单条记忆；用户取消时不显示错误提示。 */
async function remove(row: any) {
  try { await ElMessageBox.confirm(t('Delete this memory?'), t('Confirm deletion'), { type:'warning' }); await api.del(`/api/v1/memory/${row.memory_id}`); await load() }
  catch (error: any) { if (error !== 'cancel') ElMessage.error(error.message) }
}
/** 仅清空当前登录用户在所选应用范围内的启用记忆。 */
async function clearMemories() {
  try { await ElMessageBox.confirm(t('Clear your active memories for the selected application scope?'), t('Confirm clear'), { type:'warning' }); const result = await api.del('/api/v1/memory', { appId:appFilter.value } as any); ElMessage.success(translateKey('{count} memories cleared', { count: result.cleared })); await load() }
  catch (error: any) { if (error !== 'cancel') ElMessage.error(error.message) }
}
// 页面挂载时加载应用、摘要和首屏记忆列表。
onMounted(load)
</script>
