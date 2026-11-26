// 通过 Edge/Chrome 无头模式（CDP 协议）批量截取控制台功能截图。
// 用法：
//   node scripts/capture-screenshots.mjs                       # 单体版（5173 → 8080）
//   node scripts/capture-screenshots.mjs --url http://127.0.0.1:5174 --only 24-microservice-dashboard
// 可选参数：--url 前端地址、--out 输出目录、--only 逗号分隔的截图 ID、--width/--height 视口。
// 仅依赖 Node 内置 fetch 与 WebSocket，无需安装 Puppeteer 等第三方包。
import { spawn } from 'node:child_process'
import { mkdirSync, writeFileSync, existsSync, rmSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { join, resolve } from 'node:path'
import { fileURLToPath } from 'node:url'

const args = process.argv.slice(2)
const option = (name, fallback) => { const index = args.indexOf(`--${name}`); return index >= 0 ? args[index + 1] : fallback }

const FRONTEND_URL = (option('url', 'http://127.0.0.1:5173')).replace(/\/$/, '')
const OUTPUT_DIR = resolve(option('out', join(fileURLToPath(new URL('.', import.meta.url)), '..', 'docs', 'images')))
const ONLY = option('only', '') ? new Set(option('only', '').split(',').map(item => item.trim())) : null
const WIDTH = Number(option('width', '1440'))
const HEIGHT = Number(option('height', '900'))
const DEBUG_PORT = Number(option('port', '9333'))
const MAX_PAGE_HEIGHT = 2200
const BROWSER_CANDIDATES = [
  'C:\\Program Files (x86)\\Microsoft\\Edge\\Application\\msedge.exe',
  'C:\\Program Files\\Microsoft\\Edge\\Application\\msedge.exe',
  'C:\\Program Files\\Google\\Chrome\\Application\\chrome.exe'
]

// 注入到页面的轻量交互助手：Element Plus 组件没有稳定的测试钩子，因此按可见文本操作。
const PAGE_HELPERS = `
window.__s = {
  q: selector => document.querySelector(selector),
  all: selector => Array.from(document.querySelectorAll(selector)),
  text: el => (el?.textContent || '').replace(/\\s+/g, ' ').trim(),
  // 按选择器加可见文本点击元素；找不到时抛错以便截图脚本快速失败。
  click(selector, text) {
    const el = this.all(selector).find(item => !text || this.text(item).includes(text))
    if (!el) throw new Error('missing element ' + selector + ' ' + text)
    el.click()
  },
  // el-tabs 会为每个标签生成稳定的 tab-{name} 元素 ID。
  tab(name) {
    const el = document.getElementById('tab-' + name)
    if (!el) throw new Error('missing tab ' + name)
    el.click()
  },
  // 点击表格主体中指定文本的行内操作按钮。
  rowAction(text) {
    const el = this.all('.el-table__body .el-button, .el-table__body button').find(item => this.text(item) === text)
    if (!el) throw new Error('missing row action ' + text)
    el.click()
  },
  // 通过原生 setter 写入 v-model 绑定的输入框，并派发 input 事件触发 Vue 更新。
  type(selector, value) {
    const el = this.q(selector)
    if (!el) throw new Error('missing input ' + selector)
    const proto = el.tagName === 'TEXTAREA' ? HTMLTextAreaElement.prototype : HTMLInputElement.prototype
    Object.getOwnPropertyDescriptor(proto, 'value').set.call(el, value)
    el.dispatchEvent(new Event('input', { bubbles: true }))
  },
  // 打开首个已有会话；没有会话时发送一条演示问题并等待引用返回。
  async openConversation(question) {
    const session = this.q('.session-item')
    if (session) { session.click(); return 'session' }
    this.type('.composer-box textarea', question)
    await this.sleep(200)
    this.click('.composer-box .el-button', 'Send')
    return 'sent'
  },
  // 当前账号没有自有记忆时创建一条演示偏好记忆；已有记忆则不重复创建。
  async seedMemory() {
    const token = localStorage.getItem('agent_token')
    const call = async (path, init) => (await fetch(path, { ...init, headers: { 'Content-Type': 'application/json', Authorization: 'Bearer ' + token, 'Idempotency-Key': crypto.randomUUID() } })).json()
    const summary = await call('/api/v1/memory/summary', {})
    if (summary.data?.total) return
    await call('/api/v1/memory', { method: 'POST', body: JSON.stringify({ type: 'PREFERENCE', importance: 0.9, content: 'I usually use benches BENCH-A03 and BENCH-B01. My troubleshooting preference is to check interlock signals before fault codes.' }) })
    await this.sleep(500)
  },
  idle: () => !Array.from(document.querySelectorAll('.el-loading-mask')).some(mask => mask.style.display !== 'none' && getComputedStyle(mask).display !== 'none'),
  sleep: ms => new Promise(resolve => setTimeout(resolve, ms))
}
`

// 页面加载后通用的就绪条件：路由已渲染、加载遮罩消失、字体就绪。
const READY = `!!document.querySelector('#app') && window.__s.idle() && document.fonts.status !== 'loading'`

const CHAT_QUESTION = 'Which safety checks must be completed before raising the pantograph?'

// 截图清单。waitFor 为就绪表达式；action 为截图前执行的异步页面脚本；fullPage 决定是否截取整页。
const SHOTS = [
  { id: '01-login', route: '/login', anonymous: true, waitFor: `.login-card`, settle: 800, fullPage: false },
  { id: '02-dashboard', route: '/dashboard', waitFor: `document.querySelectorAll('.stat-value').length >= 4 && document.querySelector('.chart canvas') && window.__s.idle()`, settle: 1500 },
  { id: '03-agent-applications', route: '/apps', waitFor: `document.querySelector('.el-table__row') && window.__s.idle()`, settle: 1000 },
  { id: '03a-agent-application-editor', route: '/apps', waitFor: `document.querySelector('.el-table__row') && window.__s.idle()`, action: `await window.__s.sleep(400); window.__s.rowAction('Edit')`, waitForAfter: `.el-drawer .el-form`, settle: 900, fullPage: false },
  { id: '04-training-copilot', route: '/chat', waitFor: `.chat-welcome`, settle: 1000, fullPage: false },
  { id: '05-training-copilot-conversation', route: '/chat', waitFor: `.chat-panel`, action: `await window.__s.sleep(600); await window.__s.openConversation(${JSON.stringify(CHAT_QUESTION)})`, waitForAfter: `!!document.querySelector('.message-row.assistant .message-bubble')?.textContent.trim() && !document.querySelector('.message-stage')`, settleTimeout: 60000, settle: 1200, fullPage: false },
  { id: '06-knowledge-documents', route: '/knowledge', waitFor: `document.querySelector('.el-table__row') && window.__s.idle()`, settle: 1200 },
  // 首个知识库可能只包含冒烟测试上传的文档，因此切换到第二个演示知识库再执行检索。
  { id: '07-knowledge-retrieval', route: '/knowledge', waitFor: `document.querySelectorAll('.dataset-card').length >= 2 && window.__s.idle()`, action: `window.__s.all('.dataset-card')[1].click(); await window.__s.sleep(1200); window.__s.tab('search'); await window.__s.sleep(500); window.__s.type('.tabs-card .toolbar input', '受电弓升弓前的安全检查'); window.__s.click('.tabs-card .toolbar .el-button', 'Search')`, waitForAfter: `Array.from(document.querySelectorAll('.el-tab-pane .search-result')).some(el => el.offsetParent !== null)`, settle: 1200 },
  { id: '08-prompt-studio', route: '/prompts', waitFor: `.prompt-workspace textarea`, action: `window.__s.click('.el-button', 'Compile & validate')`, waitForAfter: `.compile-output`, settle: 1200 },
  { id: '09-prompt-fragments', route: '/prompts', waitFor: `.prompt-workspace textarea`, action: `window.__s.tab('fragments')`, waitForAfter: `.el-table__row`, settle: 1000 },
  { id: '09a-prompt-experiments', route: '/prompts', waitFor: `.prompt-workspace textarea`, action: `window.__s.tab('experiments')`, waitForAfter: `.el-table__row`, settle: 1000 },
  { id: '10-mcp-servers', route: '/tools', waitFor: `document.querySelector('.el-table__row') && window.__s.idle()`, settle: 1200 },
  { id: '11-tool-invocation', route: '/tools', waitFor: `.invocation, .tabs-card.mt-24 textarea`, action: `await window.__s.sleep(600); window.__s.click('.tabs-card.mt-24 .el-button', 'Invoke tool')`, waitForAfter: `.tabs-card.mt-24 .output-panel`, settleTimeout: 30000, settle: 1200 },
  { id: '12-model-gateway', route: '/models', waitFor: `document.querySelector('.el-table__row') && document.querySelector('.tabs-card.mt-24')`, action: `window.__s.click('.tabs-card.mt-24 .el-button', 'Run connection test')`, waitForAfter: `.tabs-card.mt-24 .output-panel`, settleTimeout: 30000, settle: 1200 },
  { id: '13-model-routing', route: '/models', waitFor: `document.querySelector('.el-tabs__item')`, action: `window.__s.tab('routes')`, waitForAfter: `.el-table__row`, settle: 1000 },
  { id: '14-memory-center', route: '/memory', waitFor: `document.querySelector('.el-table__row') && window.__s.idle()`, settle: 1200 },
  // 演示记忆数据属于其他演示账号；管理员没有自有记忆时先创建一条，使召回演练有可解释的命中结果。
  { id: '15-memory-recall', route: '/memory', waitFor: `.memory-search-card textarea`, action: `await window.__s.seedMemory(); window.__s.click('.el-button', 'Refresh'); await window.__s.sleep(1200); window.__s.click('.memory-search-card .el-button', 'Test recall')`, waitForAfter: `.memory-search-card .memory-result`, settle: 1200 },
  { id: '16-evaluation-studio', route: '/evaluations', waitFor: `document.querySelector('.eval-run-item') && document.querySelector('.tabs-card .metric-box') && window.__s.idle()`, settle: 1500 },
  { id: '17-runtime-monitor', route: '/monitor', waitFor: `document.querySelector('.el-table__row') && window.__s.idle()`, settle: 1200 },
  { id: '18-runtime-trace', route: '/monitor', waitFor: `document.querySelector('.el-table__row')`, action: `window.__s.rowAction('Trace')`, waitForAfter: `.el-drawer .el-timeline`, settle: 1500, fullPage: false },
  { id: '19-governance-overview', route: '/governance', waitFor: `document.querySelectorAll('.governance-card .metric-box').length >= 6 && window.__s.idle()`, settle: 1500 },
  { id: '20-governance-audit', route: '/governance', waitFor: `#tab-audit`, action: `window.__s.tab('audit'); await new Promise(resolve => { const timer = setInterval(() => { if (document.querySelector('.el-table__row') && window.__s.idle()) { clearInterval(timer); resolve() } }, 200) }); window.__s.click('.toolbar-right .el-button', 'Verify chain')`, waitForAfter: `.baseline-banner`, settleTimeout: 30000, settle: 1200 },
  { id: '21-governance-risk', route: '/governance', waitFor: `#tab-risk`, action: `window.__s.tab('risk'); await window.__s.sleep(1200); window.__s.click('.governance-card .el-button', 'Evaluate content')`, waitForAfter: `.governance-card .output-panel`, settleTimeout: 30000, settle: 1200 },
  { id: '22-governance-resilience', route: '/governance', waitFor: `#tab-resilience`, action: `window.__s.tab('resilience')`, waitForAfter: `.el-table__row`, settle: 1200 },
  { id: '22a-governance-webhooks', route: '/governance', waitFor: `#tab-resilience`, action: `window.__s.tab('resilience'); await window.__s.sleep(500); window.__s.tab('webhooks')`, waitForAfter: `.el-table__row`, settle: 1200 },
  { id: '23-resource-directory', route: '/resources', waitFor: `document.querySelector('.el-table__row') && window.__s.idle()`, settle: 1200 },
  { id: '24-microservice-dashboard', route: '/dashboard', waitFor: `document.querySelectorAll('.stat-value').length >= 4 && document.querySelector('.chart canvas') && window.__s.idle()`, settle: 1500 },
  { id: '24a-microservice-chat', route: '/chat', waitFor: `.chat-panel`, action: `await window.__s.sleep(600); await window.__s.openConversation(${JSON.stringify(CHAT_QUESTION)})`, waitForAfter: `!!document.querySelector('.message-row.assistant .message-bubble')?.textContent.trim() && !document.querySelector('.message-stage')`, settleTimeout: 60000, settle: 1200, fullPage: false },
  { id: '25-language-theme-controls', route: '/dashboard', waitFor: `document.querySelector('.stat-value') && document.querySelector('.chart canvas')`, action: `await window.__s.sleep(800); document.querySelector('.preference-controls .el-dropdown button').click()`, waitForAfter: `.el-dropdown-menu`, settle: 700, fullPage: false },
  { id: '26-dashboard-dark', route: '/dashboard', theme: 'dark', waitFor: `document.querySelectorAll('.stat-value').length >= 4 && document.querySelector('.chart canvas') && window.__s.idle()`, settle: 1500 },
  { id: '27-chat-dark', route: '/chat', theme: 'dark', waitFor: `.chat-panel`, action: `await window.__s.sleep(600); await window.__s.openConversation(${JSON.stringify(CHAT_QUESTION)})`, waitForAfter: `!!document.querySelector('.message-row.assistant .message-bubble')?.textContent.trim() && !document.querySelector('.message-stage')`, settleTimeout: 60000, settle: 1200, fullPage: false },
  { id: '28-login-zh', route: '/login', anonymous: true, locale: 'zh-CN', waitFor: `.login-card`, settle: 1200, fullPage: false },
  { id: '29-dashboard-zh', route: '/dashboard', locale: 'zh-CN', waitFor: `document.querySelectorAll('.stat-value').length >= 4 && document.querySelector('.chart canvas') && window.__s.idle()`, settle: 1800 },
  { id: '30-chat-zh', route: '/chat', locale: 'zh-CN', waitFor: `.chat-panel`, action: `await window.__s.sleep(600); await window.__s.openConversation(${JSON.stringify(CHAT_QUESTION)})`, waitForAfter: `!!document.querySelector('.message-row.assistant .message-bubble')?.textContent.trim() && !document.querySelector('.message-stage')`, settleTimeout: 60000, settle: 1500, fullPage: false },
  { id: '31-governance-zh', route: '/governance', locale: 'zh-CN', waitFor: `document.querySelectorAll('.governance-card .metric-box').length >= 6 && window.__s.idle()`, settle: 1800 }
]

const sleep = ms => new Promise(resolve => setTimeout(resolve, ms))

/** 查找本机已安装的 Edge 或 Chrome。 */
function findBrowser() {
  const browser = BROWSER_CANDIDATES.find(candidate => existsSync(candidate))
  if (!browser) throw new Error('未找到 Edge 或 Chrome，可执行文件候选：' + BROWSER_CANDIDATES.join(', '))
  return browser
}

/** 解析登录响应；兼容标准 ApiResponse 包装和裸对象两种返回结构。 */
function unwrap(payload) {
  if (payload && typeof payload === 'object' && 'data' in payload && !('token' in payload)) return payload.data
  return payload
}

/** 最小 Chrome DevTools Protocol 客户端：仅封装请求 ID 与 Promise 对应关系。 */
class CdpClient {
  constructor(url) {
    this.nextId = 1
    this.pending = new Map()
    this.socket = new WebSocket(url)
    this.ready = new Promise((resolve, reject) => {
      this.socket.onopen = resolve
      this.socket.onerror = () => reject(new Error('无法连接浏览器调试端口：' + url))
    })
    this.socket.onmessage = event => {
      const message = JSON.parse(event.data)
      const pending = this.pending.get(message.id)
      if (!pending) return
      this.pending.delete(message.id)
      if (message.error) pending.reject(new Error(message.error.message))
      else pending.resolve(message.result)
    }
  }

  send(method, params = {}) {
    const id = this.nextId++
    return new Promise((resolve, reject) => {
      this.pending.set(id, { resolve, reject })
      this.socket.send(JSON.stringify({ id, method, params }))
    })
  }
}

/** 等待浏览器调试端口就绪并返回页面类型的目标。 */
async function pageTarget(port) {
  for (let attempt = 0; attempt < 100; attempt++) {
    try {
      const targets = await (await fetch(`http://127.0.0.1:${port}/json/list`)).json()
      const page = targets.find(target => target.type === 'page')
      if (page) return page
    } catch { /* 浏览器尚未监听端口，稍后重试 */ }
    await sleep(200)
  }
  throw new Error('浏览器调试端口未就绪')
}

async function main() {
  const browser = findBrowser()
  mkdirSync(OUTPUT_DIR, { recursive: true })
  const profile = join(tmpdir(), `agent-shot-${process.pid}`)
  // 使用独立临时用户目录，避免影响用户真实的浏览器配置和会话。
  const child = spawn(browser, [
    '--headless=new', `--remote-debugging-port=${DEBUG_PORT}`, `--user-data-dir=${profile}`,
    `--window-size=${WIDTH},${HEIGHT}`, '--hide-scrollbars', '--no-first-run', '--disable-gpu',
    '--force-device-scale-factor=1', '--remote-allow-origins=*', 'about:blank'
  ], { stdio: 'ignore' })

  const captured = []
  try {
    const target = await pageTarget(DEBUG_PORT)
    const cdp = new CdpClient(target.webSocketDebuggerUrl)
    await cdp.ready
    await cdp.send('Page.enable')
    await cdp.send('Runtime.enable')
    await cdp.send('Emulation.setDeviceMetricsOverride', { width: WIDTH, height: HEIGHT, deviceScaleFactor: 1, mobile: false })

    /** 在页面上下文中执行表达式并返回结果；异常直接抛到 Node 侧。 */
    const evaluate = async (expression, awaitPromise = true) => {
      const result = await cdp.send('Runtime.evaluate', { expression, awaitPromise, returnByValue: true })
      if (result.exceptionDetails) throw new Error(`页面脚本失败：${result.exceptionDetails.exception?.description || result.exceptionDetails.text}`)
      return result.result?.value
    }
    /** 轮询直到表达式为真；纯选择器自动包装为 querySelector，超时则抛出带表达式的错误。 */
    const waitFor = async (expression, timeout = 20000) => {
      const condition = /^[.#][\w\s.,:()>\[\]='"-]*$/.test(expression) && !expression.includes('(')
        ? `document.querySelector(${JSON.stringify(expression)})`
        : expression
      const start = Date.now()
      while (Date.now() - start < timeout) {
        if (await evaluate(`(() => { try { return !!(${condition}) } catch { return false } })()`)) return
        await sleep(150)
      }
      throw new Error(`等待超时：${condition}`)
    }
    /** 导航到路由，注入助手并等待通用就绪条件。 */
    const navigate = async route => {
      await cdp.send('Page.navigate', { url: `${FRONTEND_URL}${route}` })
      await waitFor(`document.readyState === 'complete'`)
      await evaluate(PAGE_HELPERS)
      await waitFor(READY)
      await evaluate(`document.fonts.ready.then(() => true)`)
    }
    /** 先打开一次登录页以建立同源上下文，随后才能写入 localStorage。 */
    await navigate('/login')

    const login = unwrap(await (await fetch(`${FRONTEND_URL}/api/v1/auth/login`, {
      method: 'POST', headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ username: 'admin', password: 'Admin@123', tenantId: 1001 })
    })).json())
    if (!login?.token || !login?.user) throw new Error('演示账号登录失败：' + JSON.stringify(login))
    const auth = { token: login.token, user: JSON.stringify(login.user) }

    for (const shot of SHOTS) {
      if (ONLY && !ONLY.has(shot.id)) continue
      const file = join(OUTPUT_DIR, `${shot.id}.png`)
      console.log(`截图 ${shot.id} …`)
      // 偏好通过 localStorage 注入并在导航时由应用启动逻辑读取，保证首帧即为目标语言和主题。
      const prefs = shot.anonymous
        ? `localStorage.clear(); localStorage.setItem('agent_locale', ${JSON.stringify(shot.locale || 'en-US')}); localStorage.setItem('agent_theme', ${JSON.stringify(shot.theme || 'light')})`
        : `localStorage.setItem('agent_token', ${JSON.stringify(auth.token)}); localStorage.setItem('agent_user', ${JSON.stringify(auth.user)}); localStorage.setItem('agent_locale', ${JSON.stringify(shot.locale || 'en-US')}); localStorage.setItem('agent_theme', ${JSON.stringify(shot.theme || 'light')})`
      await evaluate(prefs)
      await navigate(shot.route)
      await waitFor(shot.waitFor)
      if (shot.action) await evaluate(`(async () => { ${shot.action} })()`)
      if (shot.waitForAfter) await waitFor(shot.waitForAfter, shot.settleTimeout || 20000)
      // 留出过渡动画、MutationObserver 翻译和图表重绘的时间。
      await sleep(shot.settle ?? 1000)
      await waitFor(READY)
      if (shot.locale === 'zh-CN') await sleep(600)

      let height = HEIGHT
      if (shot.fullPage !== false) {
        height = Math.min(MAX_PAGE_HEIGHT, Math.max(HEIGHT, await evaluate('Math.ceil(Math.max(document.documentElement.scrollHeight, document.body.scrollHeight))')))
      }
      await cdp.send('Emulation.setDeviceMetricsOverride', { width: WIDTH, height, deviceScaleFactor: 1, mobile: false })
      await sleep(300)
      const image = await cdp.send('Page.captureScreenshot', { format: 'png', captureBeyondViewport: false, clip: { x: 0, y: 0, width: WIDTH, height, scale: 1 } })
      await cdp.send('Emulation.setDeviceMetricsOverride', { width: WIDTH, height: HEIGHT, deviceScaleFactor: 1, mobile: false })
      const buffer = Buffer.from(image.data, 'base64')
      // 小于 10KB 的图片几乎必然是空白页，直接视为失败而不是写入画廊。
      if (buffer.length < 10_000) throw new Error(`截图 ${shot.id} 内容异常（${buffer.length} 字节）`)
      writeFileSync(file, buffer)
      captured.push({ id: shot.id, width: WIDTH, height, bytes: buffer.length })
    }
  } finally {
    child.kill()
    await sleep(500)
    try { rmSync(profile, { recursive: true, force: true }) } catch { /* 临时目录可能仍被浏览器占用，可忽略 */ }
  }
  console.log(JSON.stringify({ frontend: FRONTEND_URL, output: OUTPUT_DIR, captured }, null, 2))
}

main().catch(error => { console.error(error.message); process.exit(1) })
