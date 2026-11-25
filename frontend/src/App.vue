<template>
  <!-- 根路由出口：同步 Element Plus 语言，并由路由器选择登录页或主布局。 -->
  <el-config-provider :locale="elementLocale">
    <router-view />
  </el-config-provider>
</template>

<script setup lang="ts">
/** 应用根组件负责将界面语言同步到 Element Plus。 */
import { computed } from 'vue'
import enUs from 'element-plus/es/locale/lang/en'
import zhCn from 'element-plus/es/locale/lang/zh-cn'
import { usePreferencesStore } from './stores/preferences'

const preferences = usePreferencesStore()
const elementLocale = computed(() => preferences.locale === 'zh-CN' ? zhCn : enUs)
</script>
