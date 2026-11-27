<template>
  <!-- 公开登录页面；凭据始终由后端校验，不在浏览器本地验证。 -->
  <div class="login-page">
    <section class="login-story">
      <div class="login-brand">
        <div class="brand-mark"><el-icon :size="22"><Cpu /></el-icon></div>
        Railway Agent Platform
      </div>
      <div>
        <h1 class="login-headline">{{ t('Enterprise intelligence for') }}<em>{{ t('railway training.') }}</em></h1>
        <p class="login-copy">Build, govern, and operate domain-specific Agents with secure RAG, MCP tools, model routing, evaluations, and complete auditability.</p>
      </div>
      <div class="login-features">
        <span><el-icon><CircleCheck /></el-icon> Multi-tenant isolation</span>
        <span><el-icon><CircleCheck /></el-icon> SHA-256 audit chain</span>
        <span><el-icon><CircleCheck /></el-icon> Enterprise governance</span>
      </div>
    </section>

    <section class="login-panel">
      <div class="login-preferences"><PreferenceControls /></div>
      <div class="login-card">
        <h2>Welcome back</h2>
        <p>Sign in to the railway enterprise Agent console.</p>
        <!-- 阻止表单原生提交，使按 Enter 与点击按钮走同一异步登录流程。 -->
        <el-form ref="formRef" label-position="top" :model="form" :rules="rules" @submit.prevent="submit">
          <el-form-item label="Tenant ID" prop="tenantId">
            <el-input-number v-model="form.tenantId" :min="1" style="width: 100%" />
          </el-form-item>
          <el-form-item label="Username" prop="username">
            <el-input v-model="form.username" size="large" placeholder="Enter your username" :prefix-icon="User" />
          </el-form-item>
          <el-form-item label="Password" prop="password">
            <el-input v-model="form.password" size="large" type="password" show-password placeholder="Enter your password" :prefix-icon="Lock" />
          </el-form-item>
          <el-button class="login-submit" type="primary" size="large" :loading="loading" @click="submit">Sign in to console</el-button>
        </el-form>

        <!-- 内置凭据仅用于演示，生产环境绝不能初始化这些账户。 -->
        <div class="demo-accounts">
          <div class="muted" style="font-size: 11px; margin-bottom: 8px">DEMO ACCOUNTS · CLICK TO FILL</div>
          <div v-for="account in accounts" :key="account.username" class="demo-account" @click="fill(account)">
            <span><strong>{{ account.label }}</strong> · {{ account.username }}</span>
            <span class="mono">{{ account.password }}</span>
          </div>
        </div>

        <!-- 演示 SSO 将固定代码映射到用户，不是生产 OIDC 联邦认证。 -->
        <div class="mt-24">
          <div class="muted" style="font-size: 11px; margin-bottom: 10px">OR USE DEMO SSO</div>
          <div class="flex gap-8" style="flex-wrap: wrap">
            <el-button size="small" @click="sso('railway-admin')">Administrator</el-button>
            <el-button size="small" @click="sso('railway-teacher')">Instructor</el-button>
            <el-button size="small" @click="sso('railway-student')">Student</el-button>
          </div>
        </div>
      </div>
    </section>
  </div>
</template>

<script setup lang="ts">
/** 密码与演示 SSO 登录入口，认证结果统一写入共享认证状态仓库。 */
import { computed, reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage, type FormInstance } from 'element-plus'
import { CircleCheck, Lock, User } from '@element-plus/icons-vue'
import { useI18n } from 'vue-i18n'
import PreferenceControls from '../components/PreferenceControls.vue'
import { useAuthStore } from '../stores/auth'

const { t } = useI18n()

// 状态仓库持久化服务端返回的不透明 Token；仅登录成功后才执行路由跳转。
const auth = useAuthStore()
const router = useRouter()
// 密码和 SSO 请求共用一个加载标志，避免用户同时提交两种登录方式。
const loading = ref(false)
// 登录表单在调用认证接口前先完成本地必填校验。
const formRef = ref<FormInstance>()
// 默认填入内置演示租户和账户，便于首次启动直接体验。
const form = reactive({ tenantId: 1001, username: 'admin', password: 'Admin@123' })
const rules = computed(() => ({
  tenantId: [{ required: true, message: t('Tenant ID is required'), trigger: 'blur' }],
  username: [{ required: true, message: t('Username is required'), trigger: 'blur' }],
  password: [{ required: true, message: t('Password is required'), trigger: 'blur' }]
}))
// 演示身份覆盖管理员、教师、学员和只读审计员角色。
const accounts = [
  { label: 'Administrator', username: 'admin', password: 'Admin@123' },
  { label: 'Instructor', username: 'teacher', password: 'Teacher@123' },
  { label: 'Student', username: 'student', password: 'Student@123' },
  { label: 'Auditor', username: 'auditor', password: 'Audit@123' }
]

/** 将演示身份复制到表单，但不自动提交登录。 */
function fill(account: any) {
  form.username = account.username
  form.password = account.password
}
/** 使用租户、用户名和密码认证，成功后进入控制台。 */
async function submit() {
  if (loading.value) return
  const valid = await formRef.value?.validate().catch(() => false)
  if (!valid) return
  loading.value = true
  try {
    await auth.login({ ...form })
    // 命令式通知保留英文原文，由 DOM 国际化层翻译并在切换语言时恢复。
    ElMessage.success('Signed in successfully')
    router.push('/dashboard')
  } catch (error: any) {
    ElMessage.error(error.message)
  } finally {
    loading.value = false
  }
}
/** 使用固定演示 SSO 代码兑换与密码登录相同的不透明会话。 */
async function sso(code: string) {
  loading.value = true
  try {
    await auth.sso(code, form.tenantId)
    router.push('/dashboard')
  } catch (error: any) {
    ElMessage.error(error.message)
  } finally {
    loading.value = false
  }
}
</script>

<style scoped>
/* 英文片段之间保留词间空格；中文标题不插入可见空白。 */
html[lang="en"] .login-headline em { margin-inline-start: 0.25em; }
</style>
