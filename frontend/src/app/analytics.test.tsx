import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react'
import { createBrowserRouter } from 'react-router'
import { RouterProvider } from 'react-router/dom'
import { afterEach, beforeEach, expect, test, vi } from 'vitest'
import { mockResponse } from '../shared/api/mock.ts'
import type { StockList } from '../shared/api/types.ts'
import { save } from '../shared/storage.ts'
import { routes } from './routes.ts'

// index.html의 태그가 운영에서만 만드는 함수를 가짜로 바꿔, 아무것도 내보내지 않고 호출만 본다
const gtag = vi.fn()
const SCREENS = 'ml.screens'
let router: ReturnType<typeof createBrowserRouter>

beforeEach(() => {
  gtag.mockReset()
  vi.stubGlobal('gtag', gtag)
  vi.stubGlobal('scrollTo', () => {})
  // 쪽을 옮길 수 있게 검색 결과는 늘 3쪽까지 있다
  vi.stubGlobal('fetch', async (input: unknown) => {
    const url = new URL(String(input), 'http://localhost')
    const isSearch = url.pathname === '/api/screener'
    const { status, body } = mockResponse(isSearch ? new URL('/api/stocks', url) : url)
    if (!isSearch) return Response.json(body, { status })
    const list = body as { data: StockList }
    return Response.json({ ...list, data: { ...list.data, totalPages: 3 } })
  })
})

afterEach(() => {
  cleanup()
  router.dispose()
  window.history.replaceState(null, '', '/')
  vi.unstubAllGlobals()
  save(SCREENS, [])
  localStorage.clear()
  sessionStorage.clear()
})

const open = async (path = '/screener') => {
  window.history.pushState(null, '', path)
  router = createBrowserRouter(routes)
  render(
    <QueryClientProvider client={new QueryClient({ defaultOptions: { queries: { retry: false } } })}>
      <RouterProvider router={router} />
    </QueryClientProvider>,
  )
  await screen.findByRole('heading', { level: 1, name: '조건 검색' })
}

const click = async (name: string | RegExp) => fireEvent.click(await screen.findByRole('button', { name }))
const add = (name: string) =>
  fireEvent.click(within(screen.getByRole('group', { name: '조건' })).getByRole('button', { name }))
const search = () => click(/^(조건 \d+개로 )?검색$/)
const fillRs = (value: string) => fireEvent.change(screen.getByLabelText('RS'), { target: { value } })
const result = () => screen.findByRole('link', { name: '달빛중공업' })
// 보내면 안 되는 이벤트가 뒤늦게 나가는지 볼 만큼 기다린다
const settle = () => new Promise((resolve) => setTimeout(resolve, 50))

const sent = (prefix: string) =>
  gtag.mock.calls.filter(([command, name]) => command === 'event' && String(name).startsWith(prefix))

// 이벤트를 보낼 때 GA가 쓸 주소. 이벤트에 직접 넣지 않으면 그 전에 마지막으로 정한 값이다
const locations = (prefix: string) => {
  let current: unknown
  const found: unknown[] = []
  for (const [command, first, params] of gtag.mock.calls) {
    if (command === 'set') current = first?.page_location ?? current
    if (command === 'event' && first.startsWith(prefix)) found.push(params?.page_location ?? current)
  }
  return found
}
const at = (path: string) => window.location.origin + path

test('화면을 옮길 때만 방문을 1건씩 보내고, 어떤 이벤트에도 주소의 ? 뒤를 보내지 않는다', async () => {
  await open(`/screener?q=${encodeURIComponent('[["rs",{"min":"70"}]]')}`)
  const steps: [() => unknown, string][] = [
    [() => click('시가총액'), 'sort=marketCap'],
    [() => click('2'), 'page=2'],
    [() => click('이전 거래일'), 'date='],
    [() => (fillRs('87'), search()), '87'],
  ]
  for (const [step, changed] of steps) {
    await result()
    await step()
    await waitFor(() => expect(window.location.search).toContain(changed))
  }
  await settle()
  expect(locations('page_view')).toEqual([at('/screener')])

  fireEvent.click(screen.getByRole('link', { name: '종목' }))
  await screen.findByRole('heading', { level: 1, name: '종목' })
  await settle()
  expect(locations('page_view')).toEqual([at('/screener'), at('/stocks')])
  expect(new Set(locations(''))).toEqual(new Set([at('/screener'), at('/stocks')]))
  expect(JSON.stringify(gtag.mock.calls)).not.toContain('?')
})

// 값끼리의 순서는 정하지 않았다
const RS = { condition: 'rs', detail: expect.stringMatching(/^(within=1,min=80|min=80,within=1)$/) }
const VOLUME = { condition: 'volume', detail: 'interval=day,within=5,average=20,ratio=2,candle=bullish,minCount=1' }

test.each([
  ['조건 없이', [], 'none', []],
  ['RS, 거래량 급증 순서로', ['RS', '거래량 급증'], 'rs+volume', [RS, VOLUME]],
  ['거래량 급증, RS 순서로', ['거래량 급증', 'RS'], 'rs+volume', [RS, VOLUME]],
])('%s 검색하면 고른 조건의 묶음 1건과 조건마다 1건을 보낸다', async (_, names, conditions, details) => {
  await open()
  names.forEach(add)
  await search()
  await result()
  await settle()

  expect(sent('screener_')[0]).toEqual(['event', 'screener_search', expect.objectContaining({ conditions })])
  // 조건끼리의 순서는 정하지 않았다
  const rest = sent('screener_').slice(1)
  expect(rest).toHaveLength(details.length)
  expect(rest).toEqual(
    expect.arrayContaining(details.map((detail) => ['event', 'screener_condition', expect.objectContaining(detail)])),
  )
})

test('주소로 들어와 결과가 나오거나 틀린 값으로 검색을 누르면 보내지 않고, 고쳐서 검색하면 보낸다', async () => {
  await open(`/screener?q=${encodeURIComponent('[["rs",{"min":"70"}]]')}`)
  await result()
  fillRs('100')
  await search()
  await settle()
  expect(sent('screener_')).toEqual([])

  fillRs('87')
  await search()
  await waitFor(() => expect(sent('screener_')).toHaveLength(2))
})

test('내 조건을 불러와 검색해도 사용자가 붙인 이름은 보내지 않는다', async () => {
  save(SCREENS, [{ name: '비밀이름', conds: [['rs', { min: '80' }]] }])
  await open()
  await click('비밀이름')
  await search()
  await waitFor(() => expect(sent('screener_')).toHaveLength(2))

  expect(JSON.stringify(gtag.mock.calls)).not.toContain('비밀이름')
})
