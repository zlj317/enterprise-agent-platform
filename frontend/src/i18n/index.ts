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

/** 大小写不敏感键的优先级：后端枚举优先于普通英文标签，避免同译名冲突。 */
function keyPriority(key: string) {
  if (/^[A-Z][A-Z0-9_]*$/.test(key)) return 2
  if (/^[A-Z][a-z]/.test(key)) return 1
  return 0
}

/** 编译带占位符的消息；静态片段转义，占位符捕获任意非空动态值。 */
function compileTemplate(template: string) {
  const names: string[] = []
  const pattern = template.split(/(\{[^}]+\})/g).map(segment => {
    const placeholder = segment.match(/^\{([^}]+)\}$/)
    if (!placeholder) return segment.replace(/[.*+?^${}()|[\]\\]/g, '\\$&')
    names.push(placeholder[1])
    return '(.+?)'
  }).join('')
  return { regex: new RegExp(`^${pattern}$`), names }
}

/** 将捕获值填回消息模板；反向翻译时会先恢复占位符自身的语言。 */
function fillTemplate(template: string, names: string[], values: string[]) {
  let output = template
  names.forEach((name, index) => {
    output = output.replace(`{${name}}`, values[index])
  })
  return output
}

/** 静态字符越多，模板越具体；优先匹配专用文案，避免通用双占位符模板遮蔽。 */
function templateSpecificity(template: string) {
  return template.replace(/\{[^}]+\}/g, '').length
}

// 英文模板缓存用于中文正向翻译；大小写索引兼容 SHORT、Short-term 等后端枚举。
const templatePatterns = Object.entries(zhCN)
  .filter(([key]) => key.includes('{'))
  .map(([key, translation]) => ({ ...compileTemplate(key), translation, specificity: templateSpecificity(key) }))
  .sort((left, right) => right.specificity - left.specificity)
const normalizedKeys = new Map<string, string>()
Object.keys(zhCN).forEach(key => {
  const normalized = key.toLowerCase()
  const existing = normalizedKeys.get(normalized)
  if (!existing || keyPriority(key) > keyPriority(existing)) normalizedKeys.set(normalized, key)
})

// 通知与消息框创建后会脱离 Vue 响应式更新，需保留中文译文到英文原文的可逆映射。
const reverseExact = new Map<string, string>()
const reversePatterns: { regex: RegExp; names: string[]; key: string; specificity: number }[] = []
Object.entries(zhCN).forEach(([key, translation]) => {
  if (translation.includes('{')) {
    reversePatterns.push({ ...compileTemplate(translation), key, specificity: templateSpecificity(translation) })
    return
  }
  const existing = reverseExact.get(translation)
  if (!existing || keyPriority(key) > keyPriority(existing)) reverseExact.set(translation, key)
})
reversePatterns.sort((left, right) => right.specificity - left.specificity)

/** 将已生成的中文反馈恢复为英文消息键；仅用于通知和命令式弹窗。 */
function restoreFeedbackEnglish(value: string) {
  const normalized = value.trim().replace(/\s+/g, ' ')
  const exact = reverseExact.get(normalized)
  if (exact) return value.replace(normalized, exact)
  for (const template of reversePatterns) {
    const match = normalized.match(template.regex)
    if (!match) continue
    const values = match.slice(1).map(part => restoreFeedbackEnglish(part))
    return value.replace(normalized, fillTemplate(template.key, template.names, values))
  }
  return value
}

/** 翻译完整文本或带占位符的动态界面文案，保留未知业务内容。 */
export function translateText(value: string) {
  if (currentLocale() !== 'zh-CN') return value
  const normalized = value.trim().replace(/\s+/g, ' ')
  const exact = zhCN[normalized]
  if (exact) return value.replace(normalized, exact)
  const matchedKey = normalizedKeys.get(normalized.toLowerCase())
  if (matchedKey) return value.replace(normalized, zhCN[matchedKey])
  for (const template of templatePatterns) {
    const match = normalized.match(template.regex)
    if (!match) continue
    const translated = fillTemplate(template.translation, template.names, match.slice(1))
    return value.replace(normalized, translated)
  }
  return value
}

/** 通知与消息框支持双向切换；普通业务正文不使用反向翻译，避免改写用户数据。 */
export function translateFeedbackText(value: string) {
  return currentLocale() === 'en-US' ? restoreFeedbackEnglish(value) : translateText(value)
}
