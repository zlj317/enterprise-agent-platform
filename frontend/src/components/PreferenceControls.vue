<template>
  <div class="preference-controls">
    <el-dropdown trigger="click" @command="changeLocale">
      <el-button text :icon="Switch" :aria-label="t('Language')">
        <span class="preference-label">{{ locale === 'zh-CN' ? '中' : 'EN' }}</span>
      </el-button>
      <template #dropdown>
        <el-dropdown-menu>
          <el-dropdown-item command="zh-CN" :disabled="locale === 'zh-CN'">中文</el-dropdown-item>
          <el-dropdown-item command="en-US" :disabled="locale === 'en-US'">English</el-dropdown-item>
        </el-dropdown-menu>
      </template>
    </el-dropdown>
    <el-dropdown trigger="click" @command="changeTheme">
      <el-button text :icon="theme === 'light' ? Sunny : Moon" :aria-label="t('Theme')" />
      <template #dropdown>
        <el-dropdown-menu>
          <el-dropdown-item command="light" :disabled="theme === 'light'">{{ t('Light') }}</el-dropdown-item>
          <el-dropdown-item command="dark" :disabled="theme === 'dark'">{{ t('Dark') }}</el-dropdown-item>
        </el-dropdown-menu>
      </template>
    </el-dropdown>
  </div>
</template>

<script setup lang="ts">
/** 登录页和主布局共用的语言、主题切换控件。 */
import { computed } from 'vue'
import { Moon, Sunny, Switch } from '@element-plus/icons-vue'
import { useI18n } from 'vue-i18n'
import { usePreferencesStore, type AppLocale, type AppTheme } from '../stores/preferences'

const { t } = useI18n()
const preferences = usePreferencesStore()
// Pinia 会解包 store 上的 ref；计算属性保证切换后按钮和禁用状态立即更新。
const locale = computed(() => preferences.locale)
const theme = computed(() => preferences.theme)

function changeLocale(value: AppLocale) {
  preferences.setLocale(value)
}

function changeTheme(value: AppTheme) {
  preferences.setTheme(value)
}
</script>

<style scoped>
.preference-controls { display: inline-flex; align-items: center; gap: 2px; }
.preference-label { font-size: 12px; font-weight: 700; }
</style>
