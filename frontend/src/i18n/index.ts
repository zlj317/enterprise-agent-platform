import { createI18n } from 'vue-i18n'
import enUS from './en-US'
import zhCN from './zh-CN'

/** 应用共享国际化实例；英文目录为空并以英文消息键作为最终回退。 */
export const i18n = createI18n({
  legacy: false,
  globalInjection: true,
  locale: localStorage.getItem('agent_locale') === 'zh-CN' ? 'zh-CN' : 'en-US',
  fallbackLocale: 'en-US',
  messages: {
    'en-US': enUS,
    'zh-CN': zhCN
  },
  missingWarn: false,
  fallbackWarn: false,
  warnHtmlMessage: false
})

/** 当前界面语言；无效的持久化值始终回退到英文。 */
export function currentLocale() {
  return i18n.global.locale.value === 'zh-CN' ? 'zh-CN' : 'en-US'
}

/** 将常见后端错误转换为当前界面语言，未知错误保留原文。 */
export function localizeMessage(message: string) {
  if (currentLocale() !== 'zh-CN') return message
  return zhCN[message] || message
}

/** 按英文消息键翻译并插值；英文模式以消息键作为文案，避免依赖空目录回退。 */
export function translateKey(key: string, params?: Record<string, string | number>) {
  let message = currentLocale() === 'zh-CN' ? (zhCN[key] || key) : key
  Object.entries(params || {}).forEach(([name, value]) => {
    message = message.replaceAll(`{${name}}`, String(value))
  })
  return message
}

/** 模板消息缓存；只转义静态片段，占位符编译为可捕获任意动态值的分组。 */
const templatePatterns = Object.entries(zhCN)
  .filter(([key]) => key.includes('{'))
  .map(([key, translation]) => {
    const names: string[] = []
    const pattern = key.split(/(\{[^}]+\})/g).map(segment => {
      const placeholder = segment.match(/^\{([^}]+)\}$/)
      if (!placeholder) return segment.replace(/[.*+?^${}()|[\]\\]/g, '\\$&')
      names.push(placeholder[1])
      return '(.+?)'
    }).join('')
    return { regex: new RegExp(`^${pattern}$`), names, translation }
  })

/** 翻译完整文本或带占位符的动态界面文案，保留未知业务内容。 */
export function translateText(value: string) {
  if (currentLocale() !== 'zh-CN') return value
  const normalized = value.trim().replace(/\s+/g, ' ')
  const exact = zhCN[normalized]
  if (exact) return value.replace(normalized, exact)
  for (const template of templatePatterns) {
    const match = normalized.match(template.regex)
    if (!match) continue
    let translated = template.translation
    template.names.forEach((name, index) => {
      translated = translated.replace(`{${name}}`, match[index + 1])
    })
    return value.replace(normalized, translated)
  }
  return value
}
