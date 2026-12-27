import react from '@vitejs/plugin-react'
import type { Plugin } from 'vite'
import { defineConfig } from 'vitest/config'
import { mockResponse } from './src/shared/api/mock.ts'

// 개발 서버에서만 /api/ 요청에 가짜 응답으로 답한다. 운영 빌드에는 들어가지 않는다
const mockApi: Plugin = {
  name: 'mock-api',
  apply: 'serve',
  configureServer(server) {
    server.middlewares.use((req, res, next) => {
      if (!req.url?.startsWith('/api/')) return next()
      const { status, body } = mockResponse(new URL(req.url, 'http://localhost'))
      res.statusCode = status
      res.setHeader('Content-Type', 'application/json; charset=utf-8')
      res.end(JSON.stringify(body))
    })
  },
}

export default defineConfig({
  plugins: [react(), mockApi],
  test: {
    environment: 'jsdom',
  },
})
