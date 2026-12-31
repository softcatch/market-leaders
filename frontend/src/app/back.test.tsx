import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react'
import { createBrowserRouter } from 'react-router'
import { RouterProvider } from 'react-router/dom'
import { afterEach, beforeEach, expect, test, vi } from 'vitest'
import { mockResponse } from '../shared/api/mock.ts'
import { routes } from './routes.ts'

// jsdom은 차트를 그리지 못한다
vi.mock('../shared/chart/StockChart.tsx', () => ({ StockChart: () => null }))
vi.mock('../shared/chart/LineChart.tsx', () => ({ LineChart: () => null }))

const STOCK = '/stocks/T00001'
const SECTOR = '/sectors/1'

type Answer = 'ok' | 'pending' | 'error' | 'missing'
// 상세 화면의 요청에만 쓴다. 목록은 늘 정상으로 답한다
let detail: Answer
let router: ReturnType<typeof createBrowserRouter>

beforeEach(() => {
  detail = 'ok'
  vi.stubGlobal('fetch', async (input: unknown) => {
    const url = new URL(String(input), 'http://localhost')
    if (/^\/api\/(stocks|sectors)\/./.test(url.pathname)) {
      if (detail === 'pending') return new Promise(() => {})
      if (detail === 'error') {
        return Response.json({ success: false, error: { code: 'TEST-500', message: '지어낸 오류' } }, { status: 500 })
      }
      if (detail === 'missing') url.pathname = url.pathname.replace(/T00001|1/, '999999')
    }
    const { status, body } = mockResponse(url)
    return Response.json(body, { status })
  })
})

afterEach(() => {
  cleanup()
  router.dispose()
  window.history.replaceState(null, '', '/')
  vi.unstubAllGlobals()
  localStorage.clear()
})

// 버튼이 window.history를 보므로 앱과 같은 라우터를 쓴다.
// 다른 사이트를 보던 탭에서 주소로 연 것처럼, 앞선 방문 기록은 있고 라우터가 남긴 상태는 없게 시작한다
const open = (path: string) => {
  window.history.pushState(null, '', path)
  router = createBrowserRouter(routes)
  render(
    <QueryClientProvider client={new QueryClient({ defaultOptions: { queries: { retry: false } } })}>
      <RouterProvider router={router} />
    </QueryClientProvider>,
  )
}
const title = (name: string) => screen.findByRole('heading', { level: 1, name })
const follow = async (href: string) =>
  fireEvent.click(
    await waitFor(() => {
      const link = document.querySelector(`main a[href="${href}"]`)
      if (!link) throw new Error(`${href} 링크가 없습니다.`)
      return link
    }),
  )
const backButton = () => screen.queryByRole('button', { name: '뒤로' })
const goBack = () => fireEvent.click(screen.getByRole('button', { name: '뒤로' }))

test.each<[string, string, Answer, string, string]>([
  ['종목 상세', '불러오는 중입니다.', 'pending', STOCK, '/'],
  ['종목 상세', '데이터를 불러오지 못했습니다.', 'error', STOCK, '/'],
  ['종목 상세', '볼 수 없는 종목입니다.', 'missing', STOCK, '/'],
  ['산업군 상세', '불러오는 중입니다.', 'pending', SECTOR, '/stocks'],
  ['산업군 상세', '데이터를 불러오지 못했습니다.', 'error', SECTOR, '/stocks'],
  ['산업군 상세', '볼 수 없는 산업군입니다.', 'missing', SECTOR, '/stocks'],
])('목록에서 들어간 %s에 "%s" 문구가 보여도 "뒤로"로 목록에 돌아간다', async (_, message, answer, href, list) => {
  detail = answer
  open(list)
  await follow(href)
  await screen.findAllByText(message)

  goBack()
  await title(list === '/' ? '주도주 보드' : '종목')
  expect(window.location.pathname).toBe(list)
})

test.each([
  ['종목 상세', STOCK, '달빛중공업', SECTOR, '조선'],
  ['산업군 상세', SECTOR, '조선', STOCK, '달빛중공업'],
])('주소로 바로 연 %s에는 "뒤로"가 없고, 거기서 들어간 상세에서 돌아와도 없다', async (_, path, name, next, nextName) => {
  open(path)
  await title(name)
  expect(backButton()).toBeNull()

  await follow(next)
  await title(nextName)
  goBack()
  await title(name)
  expect(backButton()).toBeNull()
})
