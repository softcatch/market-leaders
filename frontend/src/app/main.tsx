import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { StrictMode } from 'react'
import { createRoot } from 'react-dom/client'
import { createBrowserRouter } from 'react-router'
import { RouterProvider } from 'react-router/dom'
import { shouldRetry } from '../shared/api/client.ts'
import { routes } from './routes.ts'
import './tokens.css'

// 오프라인이어도 요청을 보내야 멈추지 않고 실패로 끝난다
const queryClient = new QueryClient({
  defaultOptions: {
    // networkMode가 'always'면 refetchOnReconnect 기본값이 false가 되어 직접 켠다
    queries: { retry: shouldRetry, networkMode: 'always', refetchOnReconnect: true },
  },
})

createRoot(document.getElementById('root')!).render(
  <StrictMode>
    <QueryClientProvider client={queryClient}>
      <RouterProvider router={createBrowserRouter(routes)} />
    </QueryClientProvider>
  </StrictMode>,
)
