import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { act, cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react'
import { createMemoryRouter } from 'react-router'
import { RouterProvider } from 'react-router/dom'
import { afterEach, beforeEach, expect, test, vi } from 'vitest'
import type { StockListItem } from '../../shared/api/types.ts'
import { StockSearch } from './StockSearch.tsx'

const stock = (code: string, name: string): StockListItem => ({
  code, name, market: 'KOSDAQ', sector: { id: 1, name: '조선' },
  closePrice: 1000, changeRate: 1, rs: 50, volumeRatio: 1,
  volume: 1, tradingValue: 1000, marketCap: 1000, isNewHigh: false,
})

const THREE = [stock('T1', '달빛하나'), stock('T2', '달빛둘'), stock('T3', '달빛셋')]

// 취소를 무시하고 answer를 부를 때만 응답하는 서버. 응답 순서를 테스트가 정한다
let requests: { params: Record<string, string>; answer: (stocks: StockListItem[]) => void }[] = []

beforeEach(() => {
  requests = []
  vi.stubGlobal('fetch', (input: unknown) => {
    const { searchParams } = new URL(String(input), 'http://localhost')
    return new Promise<Response>((resolve) => {
      requests.push({
        params: Object.fromEntries(searchParams),
        answer: (stocks) =>
          resolve(
            Response.json({
              success: true,
              asOf: '2026-12-24',
              data: { totalCount: stocks.length, totalPages: Math.min(stocks.length, 1), stocks },
            }),
          ),
      })
    })
  })
})

afterEach(() => {
  cleanup()
  vi.unstubAllGlobals()
  localStorage.clear()
})

let client: QueryClient
let router: ReturnType<typeof createMemoryRouter>

const renderSearch = (path = '/') => {
  client = new QueryClient({ defaultOptions: { queries: { retry: false } } })
  router = createMemoryRouter([{ path: '*', Component: StockSearch }], {
    initialEntries: [path],
  })
  render(
    <QueryClientProvider client={client}>
      <RouterProvider router={router} />
    </QueryClientProvider>,
  )
  return () => router.state.location.pathname
}

const input = () => screen.getByRole('combobox', { name: '종목 검색' })
const type = (value: string) => fireEvent.change(input(), { target: { value } })
const press = (key: string, init = {}) => fireEvent.keyDown(input(), { key, ...init })
const wait = (ms = 20) => act(() => new Promise<void>((resolve) => setTimeout(resolve, ms)))

const requested = (query: string) =>
  waitFor(() => {
    const request = requests.find(({ params }) => params.query === query)
    if (!request) throw new Error(`"${query}" 요청이 없다`)
    return request
  })

const search = async (query: string, stocks: StockListItem[]) => {
  type(query)
  const request = await requested(query)
  request.answer(stocks)
  return stocks.length > 0 ? screen.findAllByRole('option') : []
}

const names = () => screen.queryAllByRole('option').map((option) => option.textContent)

const expectClosed = () => {
  expect(input().getAttribute('aria-expanded')).toBe('false')
  expect(screen.queryByRole('listbox')).toBeNull()
}

test('검색 결과를 8개까지 시장, 코드와 함께 보여준다', async () => {
  renderSearch()
  expectClosed()

  const options = await search('달빛', Array.from({ length: 10 }, (_, i) => stock(`T${i}`, `달빛${i}호`)))

  expect(options).toHaveLength(8)
  for (const text of ['달빛0호', 'T0', '코스닥']) expect(options[0].textContent).toContain(text)
  expect(input().getAttribute('aria-expanded')).toBe('true')
  expect(input().getAttribute('aria-controls')).toBe(screen.getByRole('listbox').id)
})

test('주소의 date와 고른 시장은 검색 요청에 넣지 않는다', async () => {
  localStorage.setItem('ml.market', '"KOSPI"')
  renderSearch('/stocks?date=2025-03-14')
  await search('달빛', THREE)

  expect(requests.map(({ params }) => params)).toEqual([{ query: '달빛' }])
})

test('화살표로 고르고 Enter로 이동하면 목록이 닫힌다', async () => {
  const path = renderSearch()
  // 키보드만으로 들어올 수 있다
  expect(input().tabIndex).toBe(0)
  await search('달빛', THREE)
  expect(input().hasAttribute('aria-activedescendant')).toBe(false)

  // 끝에서 누르면 반대쪽 끝으로 간다
  for (const [key, index] of [
    ['ArrowDown', 0],
    ['ArrowUp', 2],
    ['ArrowDown', 0],
    ['ArrowDown', 1],
  ] as const) {
    press(key)
    const options = screen.getAllByRole('option')
    expect(options.map((option) => option.getAttribute('aria-selected'))).toEqual(
      options.map((_, i) => String(i === index)),
    )
    expect(input().getAttribute('aria-activedescendant')).toBe(options[index].id)
  }

  press('Enter')
  await waitFor(() => expect(path()).toBe('/stocks/T2'))
  expectClosed()
})

test('고른 것이 없을 때 Enter는 첫 결과로 이동한다', async () => {
  const path = renderSearch()
  await search('달빛', THREE)

  press('Enter')
  await waitFor(() => expect(path()).toBe('/stocks/T1'))
  expectClosed()
})

test('결과를 누르면 그 종목으로 이동하고 목록이 닫힌다', async () => {
  const path = renderSearch()
  const options = await search('달빛', THREE)

  fireEvent.click(options[2])
  await waitFor(() => expect(path()).toBe('/stocks/T3'))
  expectClosed()
})

test.each(['클릭으로', 'Enter로'])('%s 종목 상세에 가도 주소의 date만 이어진다', async (how) => {
  const path = renderSearch('/stocks?date=2025-03-14&sort=rs')
  const [option] = await search('달빛', THREE)

  if (how === '클릭으로') fireEvent.click(option)
  else press('Enter')

  await waitFor(() => expect(path()).toBe('/stocks/T1'))
  expect(router.state.location.search).toBe('?date=2025-03-14')
})

test.each([
  ['클릭으로', 'abc'],
  ['Enter로', 'abc'],
  ['클릭으로', '2025-02-30'],
  ['Enter로', '2025-02-30'],
])('%s 종목 상세에 갈 때 형식이 틀린 date(%s)는 잇지 않는다', async (how, date) => {
  const path = renderSearch(`/stocks?date=${date}`)
  const [option] = await search('달빛', THREE)

  if (how === '클릭으로') fireEvent.click(option)
  else press('Enter')

  await waitFor(() => expect(path()).toBe('/stocks/T1'))
  expect(router.state.location.search).toBe('')
})

test('고른 뒤 같은 검색어의 결과가 줄어들면 Enter는 첫 결과로 이동한다', async () => {
  const path = renderSearch()
  await search('달빛', THREE)
  press('ArrowDown')
  press('ArrowDown')

  // 창에 다시 돌아왔을 때처럼 같은 검색어를 다시 요청한다
  act(() => void client.invalidateQueries())
  await waitFor(() => expect(requests).toHaveLength(2))
  requests[1].answer([stock('T9', '달빛아홉')])
  await waitFor(() => expect(names()).toEqual([expect.stringContaining('달빛아홉')]))

  press('Enter')
  await waitFor(() => expect(path()).toBe('/stocks/T9'))
  expectClosed()
})

test.each(['클릭으로', 'Enter로'])('종목코드에 주소의 특수 글자가 있어도 %s 그 종목에 이동한다', async (how) => {
  const path = renderSearch()
  const code = 'a/b?x=1#y'
  const [option] = await search('달빛', [stock(code, '달빛특수')])

  if (how === '클릭으로') fireEvent.click(option)
  else press('Enter')

  await waitFor(() => expect(path()).not.toBe('/'))
  const segments = path().split('/')
  expect(segments).toHaveLength(3)
  expect(segments.map(decodeURIComponent)).toEqual(['', 'stocks', code])
})

test('Esc는 목록을 닫고, 닫힌 뒤의 Enter는 이동하지 않는다', async () => {
  const path = renderSearch()
  await search('달빛', THREE)

  press('Escape')
  expectClosed()
  press('Enter')
  await wait()
  expect(path()).toBe('/')
})

test('한글 조합 중의 키는 무시한다', async () => {
  const path = renderSearch()
  await search('달빛', THREE)

  // Safari는 조합을 끝내는 키를 isComposing 없이 keyCode 229로 보낸다
  for (const key of ['ArrowDown', 'Escape', 'Enter']) {
    press(key, { isComposing: true })
    press(key, { keyCode: 229 })
  }
  await wait()

  expect(path()).toBe('/')
  expect(names()).toHaveLength(3)
  expect(input().hasAttribute('aria-activedescendant')).toBe(false)
})

test('0건이면 안내 문구를 보여준다', async () => {
  renderSearch()
  await search('없는종목', [])

  expect(
    await screen.findByText('찾는 종목이 없습니다. 종목명이나 종목코드를 확인해 주세요.'),
  ).toBeTruthy()
  expect(names()).toEqual([])
})

test('"가" 응답이 "가나" 응답보다 늦게 와도 "가나" 결과가 보인다', async () => {
  renderSearch()
  type('가')
  const late = await requested('가')
  await search('가나', [stock('T2', '가나상사')])

  late.answer([stock('T1', '가람전자')])
  await wait()

  expect(names()).toEqual([expect.stringContaining('가나상사')])
})

test('새 결과를 기다리는 동안 Enter는 이전 검색어의 종목으로 이동하지 않는다', async () => {
  const path = renderSearch()
  await search('달빛', THREE)

  // 요청을 보내기 전과 보낸 뒤를 모두 본다
  type('은하')
  press('Enter')
  const request = await requested('은하')
  press('Enter')
  await wait()
  expect(path()).toBe('/')
  // 아직 모르는 결과를 0건이라고 알리지 않는다
  expect(screen.queryByText(/찾는 종목이 없습니다/)).toBeNull()

  request.answer([stock('T9', '은하수반도체')])
  await waitFor(() => expect(['/', '/stocks/T9']).toContain(path()))
  await wait()
  expect(path()).not.toBe('/stocks/T1')
})

test.each([
  ['지우면', ''],
  ['공백만 남기면', '  '],
])('검색어를 %s 요청하지 않고 목록이 닫힌다', async (_, empty) => {
  renderSearch()
  await search('달빛', THREE)

  type(empty)
  expectClosed()
  // 입력을 잠시 모았다가 요청하는 구현도 잡을 만큼 기다린다
  await wait(500)
  expectClosed()
  expect(requests).toHaveLength(1)
})
