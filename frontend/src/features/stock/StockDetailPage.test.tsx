import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { act, cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react'
import { createMemoryRouter, Outlet } from 'react-router'
import { RouterProvider } from 'react-router/dom'
import { afterEach, beforeEach, expect, test, vi } from 'vitest'
import { mockResponse } from '../../shared/api/mock.ts'
import type { Candle } from '../../shared/api/types.ts'
import { StockDetailPage } from './StockDetailPage.tsx'

// jsdom은 차트를 그리지 못하므로 화면이 차트에 넘긴 값만 본다
type ChartProps = { candles: Candle[]; from?: string; onReachStart: () => void }
const chart = vi.hoisted(() => ({ props: undefined as unknown, history: [] as unknown[] }))
vi.mock('../../shared/chart/StockChart.tsx', () => ({
  StockChart: (props: unknown) => {
    chart.props = props
    chart.history.push(props)
    return <div data-testid="chart" />
  },
}))
const chartProps = () => {
  screen.getByTestId('chart')
  return chart.props as ChartProps
}

// 가짜 응답의 기준일은 2026-12-24, 가장 오래된 봉은 2025-02-24다
const AS_OF = '2026-12-24'
let requests: URL[] = []
let failing: (url: URL) => boolean
let respond: typeof mockResponse
// 참이면 release를 부를 때까지 답하지 않는다. 취소도 무시한다
let holding: boolean
let held: (() => void)[] = []

beforeEach(() => {
  requests = []
  failing = () => false
  holding = false
  held = []
  chart.props = undefined
  chart.history = []
  respond = mockResponse
  vi.stubGlobal('fetch', async (input: unknown) => {
    const url = new URL(String(input), 'http://localhost')
    requests.push(url)
    const { status, body } = failing(url)
      ? { status: 500, body: { success: false, error: { code: 'TEST-500', message: '지어낸 오류' } } }
      : respond(url)
    if (holding) await new Promise<void>((resolve) => held.push(resolve))
    return Response.json(body, { status })
  })
})

afterEach(() => {
  cleanup()
  vi.unstubAllGlobals()
  localStorage.clear()
})

const settle = () => act(() => new Promise<void>((resolve) => setTimeout(resolve, 20)))
const release = () => {
  holding = false
  held.splice(0).forEach((answer) => answer())
  return settle()
}

// 앱의 Layout처럼 초점을 받을 수 있는 main 안에 그린다
const routes = [
  {
    element: (
      <main tabIndex={-1}>
        <Outlet />
      </main>
    ),
    children: [{ path: '/stocks/:code', Component: StockDetailPage }],
  },
]
const open = (path: string) => {
  const router = createMemoryRouter(routes, { initialEntries: [path] })
  render(
    <QueryClientProvider client={new QueryClient({ defaultOptions: { queries: { retry: false } } })}>
      <RouterProvider router={router} />
    </QueryClientProvider>,
  )
  return router
}
const openChart = async (path: string) => {
  const router = open(path)
  await screen.findByTestId('chart')
  await settle()
  return router
}

const stockRequests = () => requests.filter(({ pathname }) => pathname.startsWith('/api/stocks'))
const candleRequests = () => requests.filter(({ pathname }) => pathname.endsWith('/candles'))
// "봉 첫날~마지막 날". 생략한 날은 비운다. to에 기준일을 넣은 것은 생략한 것과 같다
const ranges = () =>
  candleRequests().map(({ searchParams: p }) => {
    const to = p.get('to') ?? ''
    return `${p.get('interval')} ${p.get('from') ?? ''}~${to === AS_OF ? '' : to}`
  })
const candlesOf = (code: string, query: string) => {
  const { body } = mockResponse(new URL(`/api/stocks/${code}/candles?${query}`, 'http://localhost'))
  return (body as { data: { candles: Candle[] } }).data.candles
}

const click = async (name: string) => {
  fireEvent.click(screen.getByRole('button', { name }))
  await settle()
}
const reachStart = async () => {
  act(() => chartProps().onReachStart())
  await settle()
}
const pressed = (group: string) =>
  [...screen.getByRole('group', { name: group }).querySelectorAll('[aria-pressed=true]')].map((b) => b.textContent)
const main = () => screen.getByRole('main')
const fact = (name: string) => screen.getByText(name, { selector: 'dt' }).nextElementSibling?.textContent

const FIRST = 'day 2025-12-24~'

test('주소에 date가 있어도 최근 기준일을 보여주고, 일봉 최근 1년과 앞선 120봉만 요청한다', async () => {
  await openChart('/stocks/T00001?date=2026-03-13')

  expect(screen.getByRole('heading', { level: 1 }).textContent).toBe('달빛중공업')
  expect(main().textContent).toContain('12월 24일 종가')
  expect(ranges()).toEqual([FIRST])
  expect(candleRequests()[0].searchParams.get('warmup')).toBe('120')
  expect(stockRequests().filter(({ searchParams }) => searchParams.has('date'))).toEqual([])

  const { candles, from } = chartProps()
  expect(from).toBe('2025-12-24')
  expect(candles).toEqual(candlesOf('T00001', 'interval=day&from=2025-12-24&warmup=120'))
  expect([pressed('봉 단위'), pressed('조회 기간')]).toEqual([['일'], ['6개월']])
})

test('끝에 가까워지면 이전 1년을 한 번만 받아 겹치지 않게 앞에 붙이고, 가장 오래된 봉에서 멈춘다', async () => {
  await openChart('/stocks/T00001')
  holding = true
  const { onReachStart } = chartProps()
  act(() => {
    onReachStart()
    onReachStart()
  })
  await reachStart()
  await click('5년')
  const both = [FIRST, 'day 2024-12-24~2025-12-23']
  expect(ranges()).toEqual(both)
  expect(candleRequests()[1].searchParams.get('warmup')).toBe('120')

  await release()
  // 한 번에 받은 것과 같으면 중복이 없고 날짜 순서와 이동평균도 같다
  expect(chartProps().candles).toEqual(candlesOf('T00001', 'interval=day'))
  await reachStart()
  expect(ranges()).toEqual(both)
})

test('5년을 누르면 부족한 구간만 한 번에 요청하고, 받는 동안 끝에 가까워져도 겹쳐 요청하지 않는다', async () => {
  await openChart('/stocks/T00001')
  holding = true
  await click('5년')
  await reachStart()
  await release()

  expect(ranges()).toEqual([FIRST, 'day 2021-12-24~2025-12-23'])
  expect(chartProps().candles).toEqual(candlesOf('T00001', 'interval=day'))
})

test('전체를 누르면 남은 앞 구간을 한 번에 요청하고, 그 뒤 다른 기간은 요청하지 않는다', async () => {
  await openChart('/stocks/T00001')
  await click('전체')
  await click('5년')
  await click('1년')

  expect(ranges()).toEqual([FIRST, 'day ~2025-12-23'])
  expect(chartProps().candles).toEqual(candlesOf('T00001', 'interval=day'))
})

test('봉을 바꾸면 조회 기간이 기본값으로 바뀌고, 주봉, 월봉, 연봉은 처음부터 전체를 한 번만 요청한다', async () => {
  await openChart('/stocks/T00001')
  const expected = [FIRST]
  for (const [button, interval, period] of [
    ['주', 'week', '1년'],
    ['월', 'month', '5년'],
    ['년', 'year', '전체'],
  ]) {
    await click(button)
    await reachStart()
    expected.push(`${interval} ~`)
    expect([pressed('봉 단위'), pressed('조회 기간')]).toEqual([[button], [period]])
    expect(ranges()).toEqual(expected)
    expect(chartProps().candles).toEqual(candlesOf('T00001', `interval=${interval}`))
  }
  await click('일')
  expect(pressed('조회 기간')).toEqual(['6개월'])
})

test.each([
  ['봉', () => click('주'), 'T00001', 'interval=week'],
  ['종목', (router) => act(() => router.navigate('/stocks/T00021')), 'T00021', 'interval=day&from=2025-12-24&warmup=120'],
] satisfies [string, (router: ReturnType<typeof open>) => Promise<void>, string, string][])(
  '이전 구간을 받는 중에 %s을 바꾸면 늦게 온 응답이 새 차트에 섞이지 않는다',
  async (_, change, code, query) => {
    const router = await openChart('/stocks/T00001')
    holding = true
    await reachStart()
    expect(held).toHaveLength(1)
    holding = false
    await change(router)
    await waitFor(() => expect(chartProps().candles).toEqual(candlesOf(code, query)))

    await release()
    expect(chartProps().candles).toEqual(candlesOf(code, query))
  },
)

// 다음 날 5대 1 액면분할이 반영되어 모든 가격이 5분의 1이 된 응답
const NEXT = '2026-12-25'
const afterSplit: typeof mockResponse = (url) => {
  const { status, body } = mockResponse(url)
  const to = url.searchParams.get('to') ?? NEXT
  const split = (key: string, value: unknown) => {
    if (key === 'asOf') return NEXT
    if (key === 'candles' && to >= NEXT) {
      const candles = value as Candle[]
      return [...candles, { ...candles.at(-1)!, date: NEXT, highDate: NEXT, lowDate: NEXT }]
    }
    return typeof value === 'number' && /price|52w/i.test(key) ? Math.round(value / 5) : value
  }
  return { status, body: JSON.parse(JSON.stringify(body), split) }
}

test('화면을 연 뒤 새 기준일이 공개되면 수정주가가 다른 봉을 섞지 않고, 요약값과 차트를 모두 새 기준일로 바꾼다', async () => {
  await openChart('/stocks/T00001')
  respond = afterSplit
  await click('5년')

  // 분할 전 종가는 모두 4만원대 이상, 분할 뒤 종가는 모두 1만원 안팎이다
  const mixed = () =>
    (chart.history as ChartProps[]).filter(
      ({ candles }) => new Set(candles.map(({ closePrice }) => closePrice < 20_000)).size > 1,
    ).length
  expect.soft(mixed(), '두 기준일의 가격이 섞인 차트 수').toBe(0)
  await waitFor(() => {
    expect(main().textContent).toContain('12월 25일 종가')
    expect(main().textContent).toContain('10,460원')
    const { candles } = chartProps()
    const { body } = afterSplit(new URL('/api/stocks/T00001/candles?interval=day', 'http://localhost'))
    const all = (body as { data: { candles: Candle[] } }).data.candles
    expect(candles.length).toBeGreaterThan(0)
    expect(candles).toEqual(all.slice(-candles.length))
  })
  await settle()
  expect(mixed(), '두 기준일의 가격이 섞인 차트 수').toBe(0)
})

test('합병이나 상장한 날이 1년 안이면 그날의 봉부터 그리고 더 앞을 요청하지 않는다. RS가 없으면 이유를 보여준다', async () => {
  await openChart('/stocks/T00200')
  expect(chartProps().candles[0].date).toBe('2026-03-03')
  await reachStart()
  await click('전체')
  expect(ranges()).toEqual([FIRST])

  expect(fact('RS')).toBe('-')
  for (const text of ['신규 상장', 'RS는 상장하고 1년 뒤부터 나옵니다']) expect(main().textContent).toContain(text)
})

test('거래가 없는 날은 1일 범위가 "-"이고, RS가 있으면 신규 상장 안내가 없다', async () => {
  await openChart('/stocks/T00415')
  expect(fact('1일 범위')).toBe('-')
  expect(fact('RS')).toBe('23')
  expect(main().textContent).not.toMatch(/신규 상장|1년 뒤부터/)
})

test.each([
  ['STOCK-001을 받으면', '/stocks/T99999', true],
  ['종목코드가 영문과 숫자 6자리가 아니면 요청하지 않고', '/stocks/T00001-', false],
])('%s "볼 수 없는 종목입니다."만 보인다', async (_, path, asks) => {
  open(path)
  await screen.findByText('볼 수 없는 종목입니다.')
  await settle()
  expect(main().textContent).toBe('볼 수 없는 종목입니다.')
  expect(stockRequests().length > 0).toBe(asks)
})

test('요약값이나 봉을 받지 못하면 "다시 시도"로 다시 요청하고, 버튼이 사라져도 초점을 잃지 않는다', async () => {
  const isCandles = ({ pathname }: URL) => pathname.endsWith('/candles')
  failing = (url) => !isCandles(url)
  open('/stocks/T00001')

  // 처음에는 요약값이, 다시 시도한 뒤에는 봉이 실패한다
  for (const next of [isCandles, () => false]) {
    const button = await screen.findByRole('button', { name: '다시 시도' })
    expect(screen.getByRole('alert').textContent).toContain('데이터를 불러오지 못했습니다.')
    await settle()
    const before = stockRequests().length
    failing = next
    holding = true
    act(() => button.focus())
    await click('다시 시도')

    expect(stockRequests().length).toBeGreaterThan(before)
    expect(screen.queryByRole('button', { name: '다시 시도' })).toBeNull()
    expect(main().textContent).toContain('불러오는 중입니다.')
    expect(document.activeElement).not.toBe(document.body)
    await release()
  }
  await screen.findByTestId('chart')
})
