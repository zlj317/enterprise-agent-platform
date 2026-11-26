import { defineConfig, loadEnv, type Plugin } from 'vite'
import vue from '@vitejs/plugin-vue'

/** 开发中间件使用的最小请求契约，避免为 Vite 配置额外引入 Node 类型依赖。 */
interface StreamingRequest {
  method?: string
  url?: string
  headers: Record<string, string | string[] | undefined>
  on(event: 'aborted', listener: () => void): void
  off(event: 'aborted', listener: () => void): void
  [Symbol.asyncIterator](): AsyncIterator<Uint8Array | string>
}
/** 开发中间件使用的最小响应契约，只声明流式转发需要的方法。 */
interface StreamingResponse {
  statusCode: number
  headersSent: boolean
  writableEnded: boolean
  destroyed: boolean
  setHeader(name: string, value: string | number | readonly string[]): void
  flushHeaders(): void
  write(chunk: Uint8Array): void
  end(data?: string): void
  destroy(error?: Error): void
  on(event: 'close', listener: () => void): void
  off(event: 'close', listener: () => void): void
}

/**
 * 为开发服务器提供不缓冲的 SSE 转发。
 *
 * Vite 默认 HTTP 代理在当前 Node 运行时中会持续缓存小事件块，导致阶段事件
 * 到连接关闭才可见；原生 fetch 流逐块写入响应，保持与生产 Nginx 相同的行为。
 */
function sseProxy(backendUrl: string): Plugin {
  const streamPath = '/api/v1/agent/runs/stream'
  return {
    name: 'agent-sse-proxy',
    configureServer(server) {
      server.middlewares.use(async (rawReq, rawRes, next) => {
        const req = rawReq as unknown as StreamingRequest
        const res = rawRes as unknown as StreamingResponse
        if (req.method !== 'POST' || !req.url?.startsWith(streamPath)) return next()
        const controller = new AbortController()
        const abortUpstream = () => controller.abort()
        const onRequestAbort = () => abortUpstream()
        const onResponseClose = () => { if (!res.writableEnded) abortUpstream() }
        req.on('aborted', onRequestAbort)
        res.on('close', onResponseClose)
        try {
          // 先读取 JSON 请求体；认证、幂等和语言头必须原样传递给后端。
          const chunks: Uint8Array[] = []
          for await (const chunk of req) chunks.push(typeof chunk === 'string' ? new TextEncoder().encode(chunk) : chunk)
          const totalLength = chunks.reduce((sum, chunk) => sum + chunk.byteLength, 0)
          const body = new Uint8Array(totalLength)
          let offset = 0
          chunks.forEach(chunk => { body.set(chunk, offset); offset += chunk.byteLength })
          const headers = new Headers()
          Object.entries(req.headers).forEach(([name, value]) => {
            if (value !== undefined) headers.set(name, Array.isArray(value) ? value.join(', ') : value)
          })
          ;['host', 'connection', 'content-length', 'transfer-encoding', 'accept-encoding'].forEach(name => headers.delete(name))
          const target = new URL(req.url, backendUrl.endsWith('/') ? backendUrl : `${backendUrl}/`)
          const upstream = await fetch(target, { method: 'POST', headers, body, signal: controller.signal })
          res.statusCode = upstream.status
          upstream.headers.forEach((value, name) => {
            if (!['content-length', 'transfer-encoding', 'connection'].includes(name)) res.setHeader(name, value)
          })
          // 这些响应头明确告知浏览器和可能的中间层不要缓存或缓冲事件流。
          res.setHeader('Cache-Control', 'no-cache, no-transform')
          res.setHeader('X-Accel-Buffering', 'no')
          res.flushHeaders()
          if (upstream.body) {
            // 使用标准 ReadableStream 读取器，兼容未启用 DOM.AsyncIterable 的 TS 配置。
            const reader = upstream.body.getReader()
            while (true) {
              const { done, value } = await reader.read()
              if (done) break
              if (res.destroyed) { await reader.cancel(); break }
              res.write(value)
            }
          }
          res.end()
        } catch (error) {
          if (!res.headersSent) {
            res.statusCode = 502
            res.setHeader('Content-Type', 'text/plain; charset=utf-8')
            res.end('SSE proxy upstream failure')
          } else res.destroy(error instanceof Error ? error : undefined)
        } finally {
          req.off('aborted', onRequestAbort)
          res.off('close', onResponseClose)
        }
      })
    }
  }
}

export default defineConfig(({ mode }) => {
  // 开发代理只读取 BACKEND_ 前缀变量；VITE_ 前缀变量由 Vite 自身处理。
  const backendUrl = loadEnv(mode, '.', 'BACKEND_').BACKEND_URL || 'http://127.0.0.1:8080'

  return {
    plugins: [vue(), sseProxy(backendUrl)],
    // 开发服务器将 API 和文件请求代理到 Java，使本地模式始终使用同一浏览器源。
    server: {
      port: 5173,
      proxy: {
        '/api': backendUrl,
        '/files': backendUrl
      }
    },
    // 面向现代浏览器构建，并适当放宽控制台公共依赖代码块的体积告警阈值。
    build: {
      target: 'es2022',
      chunkSizeWarningLimit: 1200
    }
  }
})
