import { watch } from 'vue'
import { i18n, translateFeedbackText, translateText } from './index'

/** 通知和命令式消息框脱离 Vue 响应式更新，需要单独启用可逆翻译。 */
function isFeedbackNode(node: Node) {
  const element = node.nodeType === Node.TEXT_NODE ? node.parentElement : node as Element
  return Boolean(element?.closest('.el-message, .el-message-box, .el-notification'))
}

/** 按节点上下文选择翻译策略，业务正文始终不执行反向恢复。 */
function translateForNode(value: string, node: Node) {
  return isFeedbackNode(node) ? translateFeedbackText(value) : translateText(value)
}

/** 已扫描文本的英文原文与最后一次输出，用于 Vue 更新和语言切换时恢复。 */
const textSources = new WeakMap<Text, { source: string; output: string }>()
/** 已扫描属性的原文与最后一次输出，避免观察器翻译自身产生的变更。 */
const attributeSources = new WeakMap<Element, Map<string, { source: string; output: string }>>()
/** 不翻译业务正文、代码和用户输入；只翻译界面标签与占位提示。 */
const ignoredSelector = '[data-i18n-ignore], .message-bubble, .output-panel, .trace-output, .trace-pre, pre, code, [contenteditable="true"]'

/** 文本节点父元素是否属于不可翻译的业务内容。 */
function isIgnored(node: Node) {
  const parent = node.parentElement
  if (!parent || ['SCRIPT', 'STYLE', 'TEXTAREA', 'INPUT'].includes(parent.tagName)) return true
  return Boolean(parent.closest(ignoredSelector))
}

/** 扫描一个文本节点；外部 Vue 更新会覆盖 source，自身翻译输出不会。 */
function scanText(node: Text) {
  if (isIgnored(node)) return
  const current = node.data
  const previous = textSources.get(node)
  if (previous && current !== previous.source && current !== previous.output) {
    previous.source = current
  }
  const source = previous?.source ?? current
  const output = translateForNode(source, node)
  if (!previous) textSources.set(node, { source, output })
  else {
    previous.source = source
    previous.output = output
  }
  if (current !== output) node.data = output
}

/** 扫描元素新增子树，包含直接文本节点与所有后代节点。 */
function scanNode(node: Node) {
  if (node.nodeType === Node.TEXT_NODE) {
    scanText(node as Text)
    return
  }
  if (node.nodeType !== Node.ELEMENT_NODE) return
  const element = node as Element
  if (!element.matches(ignoredSelector)) {
    const walker = document.createTreeWalker(element, NodeFilter.SHOW_TEXT)
    let current = walker.nextNode()
    while (current) {
      scanText(current as Text)
      current = walker.nextNode()
    }
  }
  translateAttributes(element)
  element.querySelectorAll<HTMLElement>('[placeholder], [title], [aria-label], [alt]').forEach(translateAttributes)
}

/** 翻译界面属性，但绝不修改输入值、表单模型或业务正文。 */
function translateAttributes(element: Element) {
  const attributes = ['placeholder', 'title', 'aria-label', 'alt']
  let states = attributeSources.get(element)
  attributes.forEach(name => {
    if (!element.hasAttribute(name)) return
    const current = element.getAttribute(name) || ''
    let state = states?.get(name)
    if (state && current !== state.source && current !== state.output) state = { source: current, output: current }
    const source = state?.source ?? current
    const output = translateForNode(source, element)
    if (!states) {
      states = new Map()
      attributeSources.set(element, states)
    }
    states.set(name, { source, output })
    if (current !== output) element.setAttribute(name, output)
  })
}

/**
 * 在现有 Vue 页面上建立可逆的 DOM 国际化边界。
 * Element Plus 自身语言由 ElConfigProvider 管理；动态弹层、通知和表格标签由此补齐。
 */
export function installDomLocalization() {
  const scanAll = () => scanNode(document.body)
  scanAll()
  const observer = new MutationObserver(records => {
    records.forEach(record => {
      if (record.type === 'characterData') scanText(record.target as Text)
      else if (record.type === 'attributes') translateAttributes(record.target as Element)
      else record.addedNodes.forEach(scanNode)
    })
  })
  observer.observe(document.body, {
    subtree: true,
    childList: true,
    characterData: true,
    attributes: true,
    attributeFilter: ['placeholder', 'title', 'aria-label', 'alt']
  })
  watch(() => i18n.global.locale.value, scanAll, { flush: 'post' })
}
