import { readdirSync, readFileSync, statSync } from 'node:fs'
import { dirname, join, relative, resolve } from 'node:path'
import { fileURLToPath } from 'node:url'

const frontendRoot = resolve(dirname(fileURLToPath(import.meta.url)), '..')
const sourceRoot = join(frontendRoot, 'src')
const catalogPath = join(sourceRoot, 'i18n', 'zh-CN.ts')
const catalogText = readFileSync(catalogPath, 'utf8')

/** 解析中文目录中的静态对象键，并保留重复键以便发现覆盖冲突。 */
function catalogKeys(text) {
  const keys = []
  const pattern = /^\s*(['"])((?:\\.|(?!\1)[^\\])*)\1\s*:/gm
  for (const match of text.matchAll(pattern)) {
    keys.push(match[2].replace(/\\(['"\\])/g, '$1'))
  }
  return keys
}

/** 递归枚举源码文件；避免依赖平台特定的 glob 包。 */
function sourceFiles(directory) {
  return readdirSync(directory).flatMap(name => {
    const path = join(directory, name)
    return statSync(path).isDirectory() ? sourceFiles(path) : [path]
  }).filter(path => /\.(vue|ts)$/.test(path) && path !== catalogPath)
}

/** 提取显式翻译调用中的静态键；带插值的模板由运行时目录匹配，不作为静态键校验。 */
function explicitKeys(text) {
  const keys = []
  const pattern = /\b(?:t|translateKey|translateText|localizeMessage)\(\s*(['"])((?:\\.|(?!\1)[^\\])*)\1/g
  for (const match of text.matchAll(pattern)) {
    keys.push(match[2].replace(/\\(['"])/g, '$1'))
  }
  return keys
}

/** 提取模板静态文案与可翻译属性，覆盖未显式调用 t() 的既有页面。 */
function templateKeys(text) {
  const template = text.match(/<template>([\s\S]*?)<\/template>/)?.[1] || ''
  const withoutComments = template.replace(/<!--[\s\S]*?-->/g, '')
  const keys = []
  for (const match of withoutComments.matchAll(/>([^<{}]+)</g)) {
    const value = match[1].replace(/&nbsp;/gi, ' ').trim().replace(/\s+/g, ' ')
    if (/[A-Za-z]/.test(value) && !value.startsWith('$')) keys.push(value)
  }
  for (const match of withoutComments.matchAll(/(?<!:)\b(?:label|title|placeholder|aria-label|alt)="([^"]+)"/g)) {
    // 属性值中的 t('...') 已由显式调用提取，避免把整个表达式误判为文案键。
    if (/[A-Za-z]/.test(match[1]) && !/\b(?:t|translateKey|translateText|localizeMessage)\(/.test(match[1])) keys.push(match[1])
  }
  return keys
}

/** 仅检查视图样式块中的字面颜色；脚本生成的图表颜色不属于硬编码主题。 */
function hardcodedColors(text) {
  const colors = []
  for (const match of text.matchAll(/<style[^>]*>([\s\S]*?)<\/style>/g)) {
    if (/#[0-9a-f]{3,8}\b|\brgba?\(/i.test(match[1])) colors.push(match[1])
  }
  return colors
}

const allKeys = catalogKeys(catalogText)
const knownKeys = new Set(allKeys)
const duplicateKeys = [...new Set(allKeys.filter((key, index) => allKeys.indexOf(key) !== index))]
const missing = new Map()
const colorViolations = []

for (const path of sourceFiles(sourceRoot)) {
  const text = readFileSync(path, 'utf8')
  const keys = path.endsWith('.vue') ? [...explicitKeys(text), ...templateKeys(text)] : explicitKeys(text)
  for (const key of keys) {
    if (!key || !knownKeys.has(key)) {
      const file = relative(frontendRoot, path)
      if (!missing.has(file)) missing.set(file, new Set())
      missing.get(file).add(key)
    }
  }
  if (hardcodedColors(text).length) colorViolations.push(relative(frontendRoot, path))
}

let failed = false
if (duplicateKeys.length) {
  failed = true
  console.error(`Duplicate Chinese catalog keys (${duplicateKeys.length}):`)
  duplicateKeys.forEach(key => console.error(`  - ${key}`))
}
if (missing.size) {
  failed = true
  console.error('Missing Chinese catalog keys:')
  for (const [file, keys] of missing) {
    console.error(`  ${file}`)
    ;[...keys].sort().forEach(key => console.error(`    - ${key}`))
  }
}
if (colorViolations.length) {
  failed = true
  console.error('Hardcoded view colors found:')
  colorViolations.forEach(file => console.error(`  - ${file}`))
}
if (failed) process.exit(1)

console.log(`Frontend verification passed: ${knownKeys.size} Chinese keys, no missing keys or hardcoded view colors.`)
