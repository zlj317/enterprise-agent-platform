import { defineStore } from 'pinia'
import { ref } from 'vue'
import { i18n } from '../i18n'

export type AppLocale = 'zh-CN' | 'en-US'
export type AppTheme = 'light' | 'dark'

/** 在应用挂载前应用主题，避免刷新时出现浅色闪烁。 */
export function applyTheme(theme: AppTheme) {
  document.documentElement.dataset.theme = theme
  document.documentElement.style.colorScheme = theme
  localStorage.setItem('agent_theme', theme)
}

/** 持久化语言与主题偏好；两个部署版本共享同一套状态。 */
export const usePreferencesStore = defineStore('preferences', () => {
  const storedLocale = localStorage.getItem('agent_locale')
  const storedTheme = localStorage.getItem('agent_theme')
  const locale = ref<AppLocale>(storedLocale === 'zh-CN' ? 'zh-CN' : 'en-US')
  const theme = ref<AppTheme>(storedTheme === 'dark' ? 'dark' : 'light')

  function setLocale(value: AppLocale) {
    locale.value = value
    i18n.global.locale.value = value
    localStorage.setItem('agent_locale', value)
    document.documentElement.lang = value === 'zh-CN' ? 'zh-CN' : 'en'
  }

  function setTheme(value: AppTheme) {
    theme.value = value
    applyTheme(value)
  }

  function toggleTheme() {
    setTheme(theme.value === 'light' ? 'dark' : 'light')
  }

  setLocale(locale.value)
  applyTheme(theme.value)

  return { locale, theme, setLocale, setTheme, toggleTheme }
})
