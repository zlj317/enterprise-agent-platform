<template>
  <!--
    超级管理员资源浏览器。每个资源键都对应后端固定注册项；
    用户不能提交任意表名，接口仍会执行权限校验。
  -->
  <div>
    <PageHeader title="Resource directory" subtitle="Tenant-scoped administration for platform, Agent, knowledge, and operational resources.">
      <template #actions><el-tag effect="plain" type="info">Super administrator</el-tag></template>
    </PageHeader>

    <div class="resource-layout">
      <el-card class="resource-catalog">
        <el-input v-model="keyword" placeholder="Find a resource" :prefix-icon="Search" clearable />
        <template v-for="group in filteredGroups" :key="group.name">
          <div class="resource-group-title">{{ group.name }}</div>
          <div v-for="item in group.items" :key="item.key" class="resource-item" :class="{ active: item.key === selected.key }" @click="select(item)">{{ item.label }}</div>
        </template>
      </el-card>
      <section>
        <div class="flex-between mb-18"><div><h2 style="margin:0">{{ selected.label }}</h2><p class="muted" style="font-size:12px;margin:6px 0 0">{{ selected.description }}</p></div><el-tag effect="plain">{{ selected.key }}</el-tag></div>
        <!-- 切换资源时重新挂载组件，避免旧表单状态和推断列泄漏到新资源。 -->
        <ResourceManager :key="selected.key" :resource="selected.key" :id-key="selected.idKey" :fields="selected.fields || []" :columns="selected.columns || []" :editable="!selected.readOnly" :deletable="!selected.readOnly" :creatable="!selected.readOnly">
          <!-- 密钥列显示受保护标记，不展示脱敏值或已存储的凭据内容。 -->
          <template v-if="selected.key === 'users'" #password><el-tag size="small" effect="plain">Protected</el-tag></template>
          <template v-if="selected.key === 'oauth-clients'" #client_secret><el-tag size="small" effect="plain">Protected</el-tag></template>
          <template #status="{ row }"><StatusTag :value="row.status === 1 || row.status === 'ACTIVE' ? 'ACTIVE' : 'DISABLED'" /></template>
        </ResourceManager>
      </section>
    </div>
  </div>
</template>

<script setup lang="ts">
/** 配置通用管理增删改查组件的静态资源目录。 */
import { computed, ref } from 'vue'
import { useI18n } from 'vue-i18n'
import { Search } from '@element-plus/icons-vue'
import PageHeader from '../components/PageHeader.vue'
import StatusTag from '../components/StatusTag.vue'
import ResourceManager from '../components/ResourceManager.vue'

const { t } = useI18n()
const keyword = ref('')
const selectedKey = ref('tenants')
// 为仅提供简单名称字段的资源保留兼容性的备用字段结构。
const commonFields = [{ key:'name', label:'Name' }]
// 这里仅定义界面元数据；实际的表名和字段白名单由后端 ResourceController 管理。
const groups = [
  // 租户、组织、部门、用户、用户组、角色和数据范围管理。
  { name:'Identity & organization', items:[
    { key:'tenants', label:'Tenants', idKey:'tenant_id', description:'Tenant plans, limits, contacts, and lifecycle.', fields:[{ key:'tenant_code', label:'Tenant code' },{ key:'tenant_name', label:'Tenant name' },{ key:'plan_level', label:'Plan', type:'select', options:['ENTERPRISE','PROFESSIONAL','STANDARD'].map(value => ({ label:value, value })) },{ key:'sla_level', label:'SLA', type:'select', options:['STANDARD','GOLD','PLATINUM'].map(value => ({ label:value, value })) },{ key:'monthly_token_limit', label:'Monthly tokens', type:'number' },{ key:'qps_limit', label:'QPS limit', type:'number' },{ key:'storage_limit_mb', label:'Storage MB', type:'number' },{ key:'status', label:'Enabled', type:'switch' }], columns:[{ prop:'tenant_name', label:'Tenant', minWidth:180 },{ prop:'tenant_code', label:'Code', width:150 },{ prop:'plan_level', label:'Plan', width:120 },{ prop:'status', label:'Status', width:100 }] },
    { key:'orgs', label:'Organizations', idKey:'org_id', description:'Legal organizations and hierarchy.', fields:[{ key:'org_name', label:'Organization' },{ key:'credit_code', label:'Credit code' },{ key:'parent_org_id', label:'Parent ID', type:'number' },{ key:'status', label:'Enabled', type:'switch' }], columns:[{ prop:'org_name', label:'Organization', minWidth:200 },{ prop:'credit_code', label:'Credit code', width:180 },{ prop:'status', label:'Status', width:110 }] },
    { key:'depts', label:'Departments', idKey:'dept_id', description:'Department hierarchy and leaders.', fields:[{ key:'dept_name', label:'Department' },{ key:'org_id', label:'Organization ID', type:'number' },{ key:'parent_id', label:'Parent ID', type:'number' },{ key:'dept_path', label:'Path' },{ key:'status', label:'Enabled', type:'switch' }], columns:[{ prop:'dept_name', label:'Department', minWidth:180 },{ prop:'dept_path', label:'Path', minWidth:240 },{ prop:'status', label:'Status', width:100 }] },
    { key:'users', label:'Users', idKey:'user_id', description:'User accounts, profiles, and access state.', fields:[{ key:'username', label:'Username' },{ key:'password', label:'Password', type:'password' },{ key:'display_name', label:'Display name' },{ key:'email', label:'Email' },{ key:'phone', label:'Phone' },{ key:'position', label:'Position' },{ key:'account_source', label:'Source', type:'select', options:['LOCAL','SSO','OAUTH'].map(value => ({ label:value, value })) },{ key:'status', label:'Enabled', type:'switch' }], columns:[{ prop:'display_name', label:'User', minWidth:170 },{ prop:'username', label:'Username', width:140 },{ prop:'email', label:'Email', minWidth:190 },{ prop:'status', label:'Status', width:100 }] },
    { key:'groups', label:'User groups', idKey:'group_id', description:'Static and rule-based user groups.', fields:[{ key:'group_name', label:'Group name' },{ key:'group_type', label:'Type', type:'select', options:['STATIC','DYNAMIC'].map(value => ({ label:value, value })) },{ key:'match_rule', label:'Match rule', type:'json' },{ key:'status', label:'Enabled', type:'switch' }], columns:[{ prop:'group_name', label:'Group', minWidth:190 },{ prop:'group_type', label:'Type', width:120 },{ prop:'status', label:'Status', width:100 }] },
    { key:'roles', label:'Roles', idKey:'role_id', description:'Roles and default data scopes.', fields:[{ key:'role_code', label:'Role code' },{ key:'role_name', label:'Role name' },{ key:'role_type', label:'Type', type:'select', options:['SYSTEM','BUILTIN','CUSTOM'].map(value => ({ label:value, value })) },{ key:'data_scope_default', label:'Data scope', type:'select', options:['ALL','ORG','DEPT','SELF'].map(value => ({ label:value, value })) },{ key:'status', label:'Enabled', type:'switch' }], columns:[{ prop:'role_name', label:'Role', minWidth:170 },{ prop:'role_code', label:'Code', width:160 },{ prop:'data_scope_default', label:'Scope', width:120 },{ prop:'status', label:'Status', width:100 }] },
    { key:'data-scopes', label:'Data scopes', idKey:'scope_id', description:'Role-level data visibility rules.', fields:[{ key:'role_id', label:'Role ID', type:'number' },{ key:'scope_type', label:'Scope type' },{ key:'scope_value', label:'Scope value', type:'json' }], columns:[{ prop:'scope_id', label:'Scope', width:160 },{ prop:'role_id', label:'Role', width:130 },{ prop:'scope_type', label:'Type', width:140 },{ prop:'scope_value', label:'Value', minWidth:220 }] }
  ]},
  // 配额、审批、计费、集成、生命周期、灾备和合规控制。
  { name:'Platform governance', items:[
    { key:'quotas', label:'Quotas', idKey:'quota_id', description:'Tenant, organization, and user consumption limits.', fields:[{ key:'scope_level', label:'Scope', type:'select', options:['TENANT','ORG','USER'].map(value => ({ label:value, value })) },{ key:'monthly_token_limit', label:'Monthly tokens', type:'number' },{ key:'qps_limit', label:'QPS', type:'number' },{ key:'concurrent_run_limit', label:'Concurrency', type:'number' },{ key:'exceed_policy', label:'Exceed policy', type:'select', options:['BLOCK','WARN','THROTTLE'].map(value => ({ label:value, value })) },{ key:'status', label:'Enabled', type:'switch' }] },
    { key:'approvals', label:'Approvals', idKey:'approval_id', description:'Approval requests and workflow state.' },
    { key:'approval-nodes', label:'Approval nodes', idKey:'node_id', description:'Sequential approval nodes.' },
    { key:'tool-grants', label:'Tool grants', idKey:'grant_id', description:'Temporary and permanent tool access grants.' },
    { key:'export-logs', label:'Export logs', idKey:'log_id', description:'Data export and watermark records.', readOnly:true },
    { key:'bills', label:'Bills', idKey:'bill_id', description:'Monthly model consumption bills.', readOnly:true },
    { key:'changes', label:'Change records', idKey:'change_id', description:'Controlled configuration changes.' },
    { key:'webhooks', label:'Webhooks', idKey:'webhook_id', description:'Event delivery integrations.' },
    { key:'oauth-clients', label:'OAuth clients', idKey:'client_id', description:'OAuth2 client credentials and scopes.', fields:[{ key:'client_name', label:'Client name' },{ key:'client_code', label:'Client code' },{ key:'client_secret', label:'Client secret', type:'password' },{ key:'grant_types', label:'Grant types' },{ key:'scopes', label:'Scopes', type:'textarea' },{ key:'status', label:'Enabled', type:'switch' }], columns:[{ prop:'client_name', label:'Client', minWidth:180 },{ prop:'client_code', label:'Code', width:150 },{ prop:'grant_types', label:'Grant', width:160 },{ prop:'client_secret', label:'Secret', width:120 },{ prop:'status', label:'Status', width:100 }] },
    { key:'dicts', label:'Dictionaries', idKey:'dict_id', description:'Platform dictionary values.' },
    { key:'lifecycle-policies', label:'Lifecycle policies', idKey:'policy_id', description:'Retention, archive, and purge rules.' },
    { key:'dr-plans', label:'DR plans', idKey:'plan_id', description:'Disaster recovery objectives and drills.' },
    { key:'compliance-items', label:'Compliance controls', idKey:'item_id', description:'Compliance evidence and remediation.' }
  ]},
  // Agent、RAG、模型和评测资源；轨迹与用量记录刻意保持只读。
  { name:'Agent engineering', items:[
    { key:'apps', label:'Agent applications', idKey:'app_id', description:'Agent definitions and configuration.' },
    { key:'app-tools', label:'Agent-tool bindings', idKey:'id', description:'Application tool enablement.' },
    { key:'messages', label:'Messages', idKey:'msg_id', description:'Conversation messages.', readOnly:true },
    { key:'token-usage', label:'Token usage', idKey:'usage_id', description:'Model token and cost records.', readOnly:true },
    { key:'tool-logs', label:'Tool logs', idKey:'log_id', description:'Tool invocation traces.', readOnly:true },
    { key:'app-versions', label:'Application versions', idKey:'version_id', description:'Published application snapshots.' },
    { key:'prompt-templates', label:'Prompt templates', idKey:'template_id', description:'Reusable prompt templates.' },
    { key:'prompt-versions', label:'Prompt versions', idKey:'version_id', description:'Versioned prompt content.' },
    { key:'prompt-fragments', label:'Prompt fragments', idKey:'fragment_id', description:'Modular prompt components.' },
    { key:'prompt-experiments', label:'Prompt experiments', idKey:'experiment_id', description:'Prompt A/B experiments.' },
    { key:'mcp-servers', label:'MCP servers', idKey:'server_id', description:'MCP transport endpoints.' },
    { key:'tools', label:'Tools', idKey:'tool_id', description:'Governed tool definitions.' },
    { key:'sessions', label:'Sessions', idKey:'session_id', description:'Agent conversation sessions.', readOnly:true },
    { key:'runs', label:'Runs', idKey:'run_id', description:'Agent execution records.', readOnly:true },
    { key:'workflow-tasks', label:'Workflow tasks', idKey:'task_id', description:'Long-running workflow state.', readOnly:true },
    { key:'memories', label:'Memories', idKey:'memory_id', description:'Persistent user memory.' },
    { key:'datasets', label:'Knowledge datasets', idKey:'dataset_id', description:'RAG knowledge collections.' },
    { key:'documents', label:'Documents', idKey:'doc_id', description:'Knowledge documents.' },
    { key:'chunks', label:'Chunks', idKey:'chunk_id', description:'Parsed knowledge chunks.' },
    { key:'archive-logs', label:'Archive logs', idKey:'archive_id', description:'Knowledge archive actions.', readOnly:true },
    { key:'models', label:'Model configurations', idKey:'model_id', description:'Provider and model configuration.' },
    { key:'model-routes', label:'Model routes', idKey:'route_id', description:'Primary and fallback routing.' },
    { key:'eval-cases', label:'Evaluation cases', idKey:'case_id', description:'Regression questions and rubrics.' },
    { key:'eval-runs', label:'Evaluation runs', idKey:'eval_run_id', description:'Evaluation executions.' },
    { key:'eval-results', label:'Evaluation results', idKey:'result_id', description:'Case-level evaluation results.' },
    { key:'risk-rules', label:'Risk rules', idKey:'rule_id', description:'Input, output, and ingestion safety rules.' },
    { key:'risk-hits', label:'Risk hits', idKey:'hit_id', description:'Safety enforcement events.', readOnly:true }
  ]}
]
// 目录元数据随语言重新计算，字段与选项标签也同步切换。
const localizedGroups = computed(() => groups.map(group => ({
  name: t(group.name),
  items: group.items.map(item => ({
    ...item,
    label: t(item.label),
    description: t(item.description),
    searchText: `${item.label} ${item.description}`.toLowerCase(),
    fields: item.fields?.map(field => ({ ...field, label: t(field.label), options: field.options?.map(option => ({ ...option, label: t(option.label) })) })),
    columns: item.columns?.map(column => ({ ...column, label: t(column.label) }))
  }))
})))
// 本地目录搜索同时匹配当前语言、英文原文和稳定资源键，并移除空分组。
const filteredGroups = computed(() => {
  const query = keyword.value.trim().toLowerCase()
  return localizedGroups.value.map(group => ({
    ...group,
    items: group.items.filter(item => `${item.label} ${item.description} ${item.searchText} ${item.key}`.toLowerCase().includes(query))
  })).filter(group => group.items.length)
})
// 按稳定资源键保留当前选择，语言切换不会重置表单或重新挂载管理器。
const selected = computed(() => localizedGroups.value.flatMap(group => group.items).find(item => item.key === selectedKey.value) || localizedGroups.value[0].items[0])
/** 切换当前资源注册项；带资源键的 ResourceManager 会自动重新挂载。 */
function select(item: any) { selectedKey.value = item.key }
</script>
