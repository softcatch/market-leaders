import react from '@vitejs/plugin-react'
import type { Plugin } from 'vite'
import { defineConfig } from 'vitest/config'
import { mockResponse } from './src/shared/api/mock.ts'

// 백엔드 없이 개발할 때 쓰는 가짜 응답. `VITE_MOCK=1 npm run dev`로 켠다. 운영 빌드에는 들어가지 않는다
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
  plugins: [react(), process.env.VITE_MOCK === '1' && mockApi],
  server: {
    proxy: { '/api/': 'http://localhost:8080' },
  },
  test: {
    environment: 'jsdom',
  },
})
