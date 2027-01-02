import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react'
import { createBrowserRouter } from 'react-router'
import { RouterProvider } from 'react-router/dom'
import { afterEach, beforeEach, expect, test, vi } from 'vitest'
import { mockResponse } from '../shared/api/mock.ts'
import type { StockList } from '../shared/api/types.ts'
import { setFavorites } from '../shared/favorites.ts'
import { save } from '../shared/storage.ts'
import { routes } from './routes.ts'

// jsdom은 차트를 그리지 못한다
vi.mock('../shared/chart/StockChart.tsx', () => ({ StockChart: () => null }))
vi.mock('../shared/chart/LineChart.tsx', () => ({ LineChart: () => null }))

let router: ReturnType<typeof createBrowserRouter>
let requests: string[]

// 종목 목록은 3쪽까지 있고 어느 쪽이든 같은 종목이다. 마지막 쪽을 넘으면 docs/04처럼 종목만 비어 있다
beforeEach(() => {
  requests = []
  setFavorites(['T00001', 'T00013'])
  vi.stubGlobal('scrollTo', vi.fn())
  vi.stubGlobal('fetch', async (input: unknown) => {
    const url = new URL(String(input), 'http://localhost')
    requests.push(url.pathname + url.search)
    const { searchParams } = url
    const paged = url.pathname === '/api/stocks' && !searchParams.has('codes') && !searchParams.has('sectorId')
    if (paged && Number(searchParams.get('page')) <= 3) searchParams.delete('page')
    const { status, body } = mockResponse(url)
    if (!paged) return Response.json(body, { status })
    const list = body as { data: StockList }
    return Response.json({ ...list, data: { ...list.data, totalPages: 3 } })
  })
})

afterEach(() => {
  cleanup()
  router.dispose()
  window.history.replaceState(null, '', '/')
  vi.unstubAllGlobals()
  save('ml.market', 'ALL')
  localStorage.clear()
  sessionStorage.clear()
})

// 방문 기록을 세고 "뒤로"를 누르므로 앱과 같은 라우터를 쓴다
const open = (path: string) => {
  window.history.pushState(null, '', path)
  router = createBrowserRouter(routes)
  render(
    <QueryClientProvider client={new QueryClient({ defaultOptions: { queries: { retry: false } } })}>
      <RouterProvider router={router} />
    </QueryClientProvider>,
  )
}

const click = async (role: string, name: string | RegExp) => fireEvent.click(await screen.findByRole(role, { name }))
const pickCategory = async (name: string) => {
  const option = await screen.findByRole<HTMLOptionElement>('option', { name })
  fireEvent.change(screen.getByRole('combobox', { name: '대분류' }), { target: { value: option.value } })
}

// 화면에서 고른 것으로 보이는 값. 표의 정렬은 방향까지 담는다(▴ 오름차순, ▾ 내림차순)
const chosen = () =>
  [
    ...document.querySelectorAll(
      'main :is([role=tab][aria-selected=true], .bar [aria-pressed=true], .bar select, .bar input:checked, th[aria-sort], .pages [aria-current])',
    ),
  ].map((element) => {
    if (element instanceof HTMLSelectElement) return element.selectedOptions[0].textContent
    if (element instanceof HTMLInputElement) return element.labels?.[0].textContent?.trim()
    return element.textContent
  })
const expectChosen = (expected: string[]) => waitFor(() => expect(chosen()).toEqual(expected))

const NEW_HIGH = '52주 신고가만 보기'

// 열 제목은 두 번 눌러, 처음 방향이 아닌 쪽까지 남는지 본다
test.each<[string, string, (() => Promise<unknown>)[], string[], string]>([
  [
    '주도주', '/',
    [() => click('tab', /근접/), () => click('button', '등락률'), () => click('button', '등락률')],
    ['근접 1', '전체', '등락률▴'], '/stocks/T00013',
  ],
  [
    '종목', '/stocks',
    [
      () => click('checkbox', NEW_HIGH), () => click('button', '시가총액'), () => click('button', '시가총액'),
      () => click('button', '2'), () => click('button', '코스닥'), () => click('button', '2'),
    ],
    ['코스닥', NEW_HIGH, '시가총액▴', '2'], '/stocks/T00021',
  ],
  [
    '산업군', '/sectors',
    [
      () => pickCategory('산업재'), () => click('button', '3개월'),
      () => click('button', '산업군'), () => click('button', '산업군'),
    ],
    ['전체', '산업재', '3개월', '산업군▾'], '/sectors/1',
  ],
  [
    '산업군 상세', '/sectors/1',
    [() => click('button', '현재가'), () => click('button', '현재가')],
    ['전체', '현재가▴'], '/stocks/T00001',
  ],
  [
    '관심', '/watchlist',
    [() => click('button', '등락률'), () => click('button', '등락률')],
    ['전체', '등락률▴'], '/stocks/T00001',
  ],
])('%s에서 고른 값은 상세에 갔다 돌아와도 그대로이고, 고르는 동안 방문 기록이 늘지 않는다', async (_, path, steps, expected, href) => {
  open(path)
  const visits = window.history.length
  for (const step of steps) await step()
  await expectChosen(expected)
  expect(window.history.length).toBe(visits)

  const link = document.querySelector(`main a[href="${href}"]`)!
  fireEvent.click(link)
  // 불러오는 중의 "뒤로"는 곧 새 버튼으로 바뀌므로 이름이 보인 뒤에 누른다
  await screen.findByRole('heading', { level: 1, name: link.textContent! })
  fireEvent.click(screen.getByRole('button', { name: '뒤로' }))
  await waitFor(() => expect(window.location.pathname).toBe(path))

  await expectChosen(expected)
})

const LEADERS = ['돌파 2', '전체', 'RS▾']
const STOCKS = ['전체', 'RS▾', '1']
const SECTORS = ['전체', '전체', '1개월', '그룹 RS▾']

// 맞는 값이 먼저 통과해야 틀린 값의 결과도 뜻이 있다. 이름과 값은 API(docs/04)와 같다
test.each([
  ['맞는 값', '/?tab=near&sort=changeRate&dir=asc', ['근접 1', '전체', '등락률▴']],
  ['맞는 값', '/stocks?newHigh=true&sort=marketCap&dir=asc&page=2', ['전체', NEW_HIGH, '시가총액▴', '2']],
  ['맞는 값', '/sectors?categoryId=1&change=3m&sort=name&dir=desc', ['전체', '산업재', '3개월', '산업군▾']],
  ['틀린 값', '/?tab=bad&sort=constructor&dir=bad', LEADERS],
  ['이 화면에 없는 정렬', '/?sort=marketCap&dir=desc', LEADERS],
  ['틀린 값', '/stocks?newHigh=bad&sort=constructor&dir=bad&page=bad', STOCKS],
  ['없앤 시장 정렬', '/stocks?sort=market&dir=asc', STOCKS],
  ['0쪽', '/stocks?page=0', STOCKS],
  ['음수 쪽', '/stocks?page=-1', STOCKS],
  ['소수 쪽', '/stocks?page=1.5', STOCKS],
  ['마지막을 넘는 쪽', '/stocks?page=99', STOCKS],
  ['틀린 값', '/sectors?categoryId=bad&change=bad&sort=constructor&dir=bad', SECTORS],
  ['목록에 없는 대분류', '/sectors?categoryId=999', SECTORS],
])('주소에 %s(%s)이 있으면 맞는 값만 쓰고 나머지는 기본값이나 1쪽으로 보인다', async (_, path, expected) => {
  open(path)

  await expectChosen(expected)
  if (path.startsWith('/sectors')) await screen.findByRole('link', { name: '조선' })
  expect(requests.filter((url) => /=(bad|constructor|market|0|-1|1\.5)(&|$)/.test(url))).toEqual([])
})
