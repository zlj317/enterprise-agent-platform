<template>
  <!-- 已认证用户使用的桌面端与移动端外壳；路由守卫负责拦截未登录访问。 -->
  <div class="app-shell">
    <aside class="sidebar" :class="{ open: mobileOpen }">
      <div class="brand">
        <div class="brand-mark"><el-icon :size="22"><Cpu /></el-icon></div>
        <div>
          <div class="brand-title">Railway Agent</div>
          <div class="brand-sub">Enterprise Platform</div>
        </div>
      </div>
      <!-- 菜单显隐只改善使用体验；每个 API 仍会由后端独立执行权限校验。 -->
      <el-menu :default-active="activePath" router>
        <el-menu-item-group v-for="group in visibleGroups" :key="group.title" :title="group.title">
          <el-menu-item v-for="item in group.items" :key="item.path" :index="item.path" :route="item.path">
            <el-icon><component :is="item.icon" /></el-icon>
            <span>{{ item.label }}</span>
          </el-menu-item>
        </el-menu-item-group>
      </el-menu>
      <!-- 当前服务状态仅为演示展示，不代表真实基础设施探测结果。 -->
      <div class="sidebar-footer">
        <div class="system-pill"><span class="pulse-dot"></span><span>All core services operational</span></div>
      </div>
    </aside>

    <!-- 点击移动端抽屉外的遮罩将其关闭，并恢复页面交互。 -->
    <div v-if="mobileOpen" class="mobile-backdrop" @click="mobileOpen = false" />

    <section class="main-shell">
      <header class="topbar">
        <div class="topbar-left">
          <el-button class="mobile-menu" text :icon="Menu" @click="mobileOpen = true" />
          <div class="page-crumb">Console <span>/</span> <strong>{{ currentTitle }}</strong></div>
        </div>
        <div class="topbar-right">
          <PreferenceControls />
          <div class="tenant-chip"><el-icon><OfficeBuilding /></el-icon>{{ auth.user?.tenantName || 'Railway tenant' }}</div>
          <!-- 仅查询待审批总数；审计链和环境标签属于演示元数据。 -->
          <el-popover placement="bottom-end" :width="300" trigger="click">
            <template #reference>
              <el-badge :value="notificationCount" :hidden="!notificationCount" type="danger">
                <el-button text :icon="Bell" circle />
              </el-badge>
            </template>
            <div class="health-list">
              <div class="health-row"><span>Pending approvals</span><strong>{{ notificationCount }}</strong></div>
              <div class="health-row"><span>Audit chain</span><StatusTag value="SUCCESS" label="Verified" /></div>
              <div class="health-row"><span>Environment</span><span class="muted">Demo</span></div>
            </div>
          </el-popover>
          <el-dropdown trigger="click" @command="handleCommand">
            <div class="user-trigger">
              <el-avatar :size="34" class="brand-avatar">
                {{ initials }}
              </el-avatar>
              <div><div class="user-name">{{ auth.user?.displayName || auth.user?.username }}</div><div class="user-role">{{ roleLabel }}</div></div>
              <el-icon><ArrowDown /></el-icon>
            </div>
            <template #dropdown>
              <el-dropdown-menu>
                <el-dropdown-item command="profile">Profile & permissions</el-dropdown-item>
                <el-dropdown-item command="logout" divided>Sign out</el-dropdown-item>
              </el-dropdown-menu>
            </template>
          </el-dropdown>
        </div>
      </header>
      <!-- 子路由页面统一继承此已认证布局。 -->
      <main class="page-content"><router-view /></main>
    </section>

    <!-- 展示缓存的用户身份信息；这些前端数据不能作为授权依据。 -->
    <el-drawer v-model="profileVisible" title="Profile & permissions" size="380px">
      <el-descriptions :column="1" border>
        <el-descriptions-item label="User">{{ auth.user?.displayName }}</el-descriptions-item>
        <el-descriptions-item label="Account">{{ auth.user?.username }}</el-descriptions-item>
        <el-descriptions-item label="Roles">{{ auth.user?.roleCodes }}</el-descriptions-item>
        <el-descriptions-item label="Tenant">{{ auth.user?.tenantId }}</el-descriptions-item>
      </el-descriptions>
      <h3 class="section-title mt-24">Permission scopes</h3>
      <div class="flex gap-8" style="flex-wrap: wrap">
        <el-tag v-for="permission in auth.user?.permissions || []" :key="permission" effect="plain" size="small">{{ permission }}</el-tag>
        <el-tag v-if="auth.isSuperAdmin" type="warning" effect="plain">SUPER_ADMIN · all permissions</el-tag>
      </div>
    </el-drawer>
  </div>
</template>

<script setup lang="ts">
/**
 * 应用主布局：按权限过滤导航、展示用户身份摘要和待审批角标。
 * 后端 PermissionService 始终是真正的安全授权边界。
 */
import { computed, onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { useI18n } from 'vue-i18n'
import { ArrowDown, Bell, Cpu, Menu, OfficeBuilding } from '@element-plus/icons-vue'
import PreferenceControls from '../components/PreferenceControls.vue'
import StatusTag from '../components/StatusTag.vue'
import { api } from '../api/http'
import { useAuthStore } from '../stores/auth'

const { t } = useI18n()

// Pinia 提供缓存身份和界面权限辅助方法，路由状态用于驱动当前导航高亮。
const auth = useAuthStore()
const route = useRoute()
const router = useRouter()
// 移动菜单与个人信息抽屉的显隐仅属于当前布局实例。
const mobileOpen = ref(false)
const profileVisible = ref(false)
// 待审批角标只在挂载时加载一次；生产环境应定期刷新或订阅实时事件。
const notificationCount = ref(0)
// 使用当前路由路径保持菜单高亮与浏览器历史导航同步。
const activePath = computed(() => route.path)
const initials = computed(() => String(auth.user?.displayName || auth.user?.username || 'U').slice(0, 1).toUpperCase())
// 根据演示角色代码生成友好名称，该映射本身不授予任何权限。
const roleLabel = computed(() => {
  const roles = String(auth.user?.roleCodes || '')
  if (roles.includes('SUPER_ADMIN')) return t('Platform administrator')
  if (roles.includes('AUDITOR')) return t('Security auditor')
  if (roles.includes('TEACHER')) return t('Training instructor')
  if (roles === 'OAUTH_CLIENT') return t('OAuth client')
  return t('Platform member')
})

// 静态导航注册表集中维护路由、图标和所需权限，便于统一审计与调整。
const groups = [
  { title: 'Workspace', items: [
    { path: '/dashboard', label: 'Overview', icon: 'Odometer', permission: 'dashboard:view' },
    { path: '/apps', label: 'Agent applications', icon: 'Grid', permission: 'agent:app:list' },
    { path: '/chat', label: 'Training copilot', icon: 'ChatDotRound', permission: 'chat:use' }
  ]},
  { title: 'AI engineering', items: [
    { path: '/knowledge', label: 'Knowledge & RAG', icon: 'Collection', permission: 'kb:manage' },
    { path: '/prompts', label: 'Prompt studio', icon: 'MagicStick', permission: 'prompt:manage' },
    { path: '/tools', label: 'MCP & tools', icon: 'Connection', permission: 'tool:manage' },
    { path: '/models', label: 'Model gateway', icon: 'Cpu', permission: 'model:manage' },
    { path: '/memory', label: 'Memory center', icon: 'Files', permission: 'memory:view' }
  ]},
  { title: 'Quality & operations', items: [
    { path: '/evaluations', label: 'Evaluations', icon: 'Histogram', permission: 'eval:view' },
    { path: '/monitor', label: 'Runtime monitor', icon: 'DataLine', permission: 'monitor:run:view' }
  ]},
  { title: 'Governance', items: [
    { path: '/governance', label: 'Governance center', icon: 'Lock', permission: 'audit:log:query' }
  ]},
  { title: 'Administration', items: [
    { path: '/resources', label: 'Resource directory', icon: 'Management', permission: 'sys:user:manage' }
  ]}
]
// 隐藏无权限链接并移除空分组；直接访问 URL 时仍由 API 执行授权校验。
const visibleGroups = computed(() => groups.map(group => ({
  ...group,
  title: t(group.title),
  items: group.items.filter(item => auth.hasPermission(item.permission)).map(item => ({ ...item, label: t(item.label) }))
})).filter(group => group.items.length))
const currentTitle = computed(() => {
  const label = groups.flatMap(group => group.items).find(item => item.path === route.path)?.label || 'Overview'
  return t(label)
})

/** 执行账户菜单操作；本地退出登录后返回登录页。 */
function handleCommand(command: string) {
  if (command === 'logout') {
    auth.logout()
    router.push('/login')
  } else {
    profileVisible.value = true
  }
}

// 只获取待审批总数；无权限或请求失败时按零条展示，避免阻塞布局。
onMounted(async () => {
  try {
    const result = await api.get('/api/v1/resources/approvals', { page: 1, size: 1 })
    notificationCount.value = Number(result.total || 0)
  } catch {
    notificationCount.value = 0
  }
})
</script>

<style scoped>
/* 作用域遮罩样式仅作用于当前组件，避免移动端规则影响子路由页面。 */
.mobile-backdrop { position: fixed; inset: 0; z-index: 25; background: var(--overlay); backdrop-filter: blur(2px); }
.brand-avatar { background: linear-gradient(135deg, var(--primary), var(--accent)); }
@media (max-width: 900px) { .sidebar.open { box-shadow: 20px 0 60px var(--shadow-strong); } }
</style>
