import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { act, cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react'
import { createMemoryRouter, Outlet } from 'react-router'
import { RouterProvider } from 'react-router/dom'
import { afterEach, beforeEach, expect, test, vi } from 'vitest'
import { mockResponse as shortResponse } from '../../shared/api/mock.ts'
import type { Candle } from '../../shared/api/types.ts'
import { Toast } from '../../shared/Toast.tsx'
import { hideToast } from '../../shared/toast.ts'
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
// 처음 받는 1년 앞에 300봉이 넘게 있도록 일봉을 2024-07-01까지 늘린다. 2024-12-24 앞은 300봉이 안 된다
const mockResponse: typeof shortResponse = (url) => {
  const response = shortResponse(url)
  const { searchParams: p, pathname } = url
  if (!pathname.endsWith('/candles') || p.get('interval') !== 'day' || response.status !== 200) return response
  const { body } = shortResponse(new URL(`${pathname}?interval=day`, url))
  const known = (body as { data: { candles: Candle[] } }).data.candles
  if (known[0].date !== '2025-02-24') return response // 늦게 상장한 종목

  const older: Candle[] = []
  for (let time = Date.parse('2024-07-01'); time < Date.parse('2025-02-24'); time += 86_400_000) {
    const date = new Date(time).toISOString().slice(0, 10)
    if (new Date(time).getUTCDay() % 6 !== 0) older.push({ ...known[older.length], date, highDate: date, lowDate: date })
  }
  const all = [...older, ...known].filter(({ date }) => date <= (p.get('to') ?? AS_OF))
  const from = p.get('from')
  const start = from ? all.findIndex(({ date }) => date >= from) - Number(p.get('warmup') ?? 120) : 0
  return { ...response, body: { ...(body as object), data: { candles: all.slice(Math.max(0, start)) } } }
}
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
  hideToast()
  vi.unstubAllGlobals()
  localStorage.clear()
})

const settle = () => act(() => new Promise<void>((resolve) => setTimeout(resolve, 20)))
const release = () => {
  holding = false
  held.splice(0).forEach((answer) => answer())
  return settle()
}

// 앱의 Layout처럼 초점을 받을 수 있는 main과 공통 안내 안에 그린다
const routes = [
  {
    element: (
      <>
        <main tabIndex={-1}>
          <Outlet />
        </main>
        <Toast />
      </>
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

// 보조지표 메뉴의 투자심리도
const LABELS = { period: '기간', high: '과열 기준', low: '침체 기준' }
const openMenu = async () => {
  const button = await screen.findByRole('button', { name: '보조지표' })
  if (button.getAttribute('aria-expanded') !== 'true') fireEvent.click(button)
  return screen.getByRole('checkbox', { name: '투자심리도' }) as HTMLInputElement
}
const toggle = async () => {
  fireEvent.click(await openMenu())
  await settle()
}
const input = (name: keyof typeof LABELS) =>
  within(screen.getByRole('region', { name: '보조지표' })).getByLabelText(LABELS[name]) as HTMLInputElement
const enter = async (name: keyof typeof LABELS, value: string) => {
  await openMenu()
  fireEvent.change(input(name), { target: { value } })
  fireEvent.blur(input(name))
  await settle()
}
// 켜짐 여부, 기간, 과열 기준, 침체 기준
const settings = async () => [(await openMenu()).checked, input('period').value, input('high').value, input('low').value]
const DEFAULTS = [false, '12', '75', '25']
const CHART = 'ml.chart'
const saved = () => JSON.parse(localStorage.getItem(CHART)!) as Record<string, unknown>
const reload = async () => {
  cleanup()
  await openChart('/stocks/T00001')
}

// 이동평균선 메뉴
const openLines = async () => {
  const button = await screen.findByRole('button', { name: '이동평균선' })
  if (button.getAttribute('aria-expanded') !== 'true') fireEvent.click(button)
  return within(screen.getByRole('region', { name: '이동평균선 설정' }))
}
const valuesOf = (fields: HTMLElement[]) => fields.map((field) => (field as HTMLInputElement).value)
// 선마다 "기간 색"
const lines = async () => {
  const menu = await openLines()
  const colors = valuesOf(menu.queryAllByLabelText(/일선 색$/))
  return valuesOf(menu.queryAllByLabelText('기간')).map((period, i) => `${period} ${colors[i]}`)
}
const change = async (field: HTMLElement, value: string) => {
  fireEvent.change(field, { target: { value } })
  fireEvent.blur(field)
  await settle()
}
const changePeriod = async (index: number, value: string) =>
  change((await openLines()).getAllByLabelText('기간')[index], value)
const DEFAULT_LINES = ['5 #2f9e5b', '20 #d6343c', '60 #ee8a2b', '120 #7b3fb0']

const FIRST = 'day 2025-12-24~'

test('주소에 date가 있어도 최근 기준일을 보여주고, 일봉 최근 1년과 앞선 300봉만 요청한다', async () => {
  await openChart('/stocks/T00001?date=2026-03-13')

  expect(screen.getByRole('heading', { level: 1 }).textContent).toBe('달빛중공업')
  expect(main().textContent).toContain('12월 24일 종가')
  expect(ranges()).toEqual([FIRST])
  expect(candleRequests()[0].searchParams.get('warmup')).toBe('300')
  expect(stockRequests().filter(({ searchParams }) => searchParams.has('date'))).toEqual([])

  const { candles, from } = chartProps()
  expect(from).toBe('2025-12-24')
  expect(candles).toEqual(candlesOf('T00001', 'interval=day&from=2025-12-24&warmup=300'))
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
  expect(candleRequests()[1].searchParams.get('warmup')).toBe('300')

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
  ['종목', (router) => act(() => router.navigate('/stocks/T00021')), 'T00021', 'interval=day&from=2025-12-24&warmup=300'],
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

test('산업군 링크에 날짜가 남고, 등락률이 없으면 전일 대비 금액 옆에 "-"가 보인다', async () => {
  respond = (url) => {
    const response = mockResponse(url)
    if (url.pathname.endsWith('/candles')) return response
    const body = response.body as { data: object }
    return { ...response, body: { ...body, data: { ...body.data, changeRate: null } } }
  }
  await openChart('/stocks/T00001?date=2026-12-23')
  expect.soft(screen.queryByRole('link', { name: '조선' })?.getAttribute('href')).toBe('/sectors/1?date=2026-12-23')
  expect(main().textContent).toMatch(/\+2,300원 \(?-/)
  expect(main().textContent).not.toContain('0.00%')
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

test('거래가 없는 날은 1일 범위가 "-"이고, RS가 있으면 신규 상장 안내가 없다. 산업군이 없으면 링크 없는 "미정"이다', async () => {
  await openChart('/stocks/T00415')
  expect(fact('1일 범위')).toBe('-')
  expect(fact('RS')).toBe('23')
  expect(main().textContent).not.toMatch(/신규 상장|1년 뒤부터/)
  expect(screen.getByText('미정').closest('a')).toBeNull()
})

test('"정기공시 보기"는 보고 있는 종목의 정기공시만 거른 DART 검색을 새 창으로 열고, 새 창임을 이름으로 알린다', async () => {
  await openChart('/stocks/T00415')
  const link = screen.getByRole('link', { name: /정기공시 보기.*\(새 창\)/ }) as HTMLAnchorElement
  const { origin, pathname, searchParams } = new URL(link.href)
  expect(origin + pathname).toBe('https://dart.fss.or.kr/dsab007/main.do')
  expect([...searchParams].map((pair) => pair.join('=')).sort()).toEqual([
    'autoSearch=Y',
    'option=corp',
    ...['A001', 'A002', 'A003', 'A004', 'A005'].map((type) => `publicType=${type}`),
    'textCrpNm=T00415',
  ])
  expect(link.target).toBe('_blank')
  expect(link.rel.split(' ')).toEqual(expect.arrayContaining(['noopener', 'noreferrer']))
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
    // 봉을 받지 못해도 보조지표 메뉴는 쓸 수 있다
    if (candleRequests().length > 0) await toggle()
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
  expect(await settings()).toEqual([true, '12', '75', '25'])
})

test('투자심리도는 기본이 꺼짐, 12봉, 75%, 25%이고, 바꾼 값은 봉을 바꾸거나 새로고침해도 유지된다', async () => {
  await openChart('/stocks/T00001')
  expect(await settings()).toEqual(DEFAULTS)

  await toggle()
  await enter('period', '60')
  await enter('high', '100')
  await enter('low', '0')
  const changed = [true, '60', '100', '0']
  await click('주')
  expect(await settings()).toEqual(changed)
  await reload()
  expect(await settings()).toEqual(changed)
})

test.each([
  ['period', '4', '기간은 5에서 60 사이로 넣어 주세요.'],
  ['period', '61', '기간은 5에서 60 사이로 넣어 주세요.'],
  ['period', '12.5', '기간은 5에서 60 사이로 넣어 주세요.'],
  ['high', '101', '기준은 0에서 100 사이 정수로 넣어 주세요.'],
  ['low', '-1', '기준은 0에서 100 사이 정수로 넣어 주세요.'],
  ['low', '10.5', '기준은 0에서 100 사이 정수로 넣어 주세요.'],
  ['low', '', '기준은 0에서 100 사이 정수로 넣어 주세요.'],
  ['low', '80', '과열 기준은 침체 기준보다 커야 합니다.'],
  ['low', '81', '과열 기준은 침체 기준보다 커야 합니다.'],
] as const)('투자심리도의 %s에 "%s"을 넣으면 안내가 나오고, 차트와 저장값은 그대로다', async (name, value, message) => {
  await openChart('/stocks/T00001')
  await toggle()
  await enter('period', '5')
  await enter('high', '80')
  const before = [JSON.stringify(chartProps()), saved()]

  await enter(name, value)
  expect(screen.getByRole('alert').textContent).toBe(message)
  expect([JSON.stringify(chartProps()), saved()]).toEqual(before)
  await reload()
  expect(await settings()).toEqual([true, '5', '80', '25'])
})

// 영역 높이의 비율. 투자심리도를 켰을 때(3)와 껐을 때(2)를 따로 저장한다
const SIZE = { 3: [60, 21, 19], 2: [72, 28] }
const customize = async () => {
  await toggle()
  await enter('period', '20')
  await changePeriod(0, '299')
  // jsdom에서는 경계선을 끌 수 없어, 끌어서 저장된 값을 넣고 다시 연다
  localStorage.setItem(CHART, JSON.stringify({ ...saved(), size: { 3: [50, 30, 20], 2: [60, 40] } }))
  await reload()
  expect(await settings()).toEqual([true, '20', '75', '25'])
}

test('초기화하면 이동평균선, 투자심리도, 영역 높이만 기본값이 되고 취소하면 돌아온다. 이미 기본값이면 아무 일도 하지 않는다', async () => {
  await openChart('/stocks/T00001')
  await click('초기화')
  expect(screen.queryByRole('button', { name: '취소' })).toBeNull()

  await customize()
  await click('주')
  await click('전체')
  const before = saved()
  const view = () => [pressed('봉 단위'), pressed('조회 기간')]

  await click('초기화')
  expect(screen.getByText('차트 설정을 초기화했습니다.')).toBeTruthy()
  expect(await settings()).toEqual(DEFAULTS)
  expect(await lines()).toEqual(DEFAULT_LINES)
  expect(saved().size).toEqual(SIZE)
  expect(view()).toEqual([['주'], ['전체']])

  await click('취소')
  expect(await settings()).toEqual([true, '20', '75', '25'])
  expect((await lines())[0]).toBe('299 #2f9e5b')
  expect(saved()).toEqual(before)
  expect(view()).toEqual([['주'], ['전체']])
})

const numbers = /(?<=[:[,])\d+(\.\d+)?/g
test.each([
  ['영역 높이만 빠지면', () => '{"psy":true,"pn":12,"ph":75,"pl":25}'],
  ['범위를 벗어나면', (text) => text.replace(numbers, '-1')],
  ['숫자가 없으면', (text) => text.replace(numbers, 'null')],
] satisfies [string, (text: string) => string][])('저장된 차트 설정이 %s 기본값으로 보인다', async (_, damage) => {
  await openChart('/stocks/T00001')
  const initial = JSON.stringify(chartProps())
  await customize()
  localStorage.setItem(CHART, damage(localStorage.getItem(CHART)!))

  await reload()
  expect(await settings()).toEqual(DEFAULTS)
  expect(JSON.stringify(chartProps())).toBe(initial)
})

test('이동평균선이 없던 저장값에서 시작해도 투자심리도와 영역 높이는 그대로이고, 바꾼 선은 새로고침해도 유지되며 기본값으로 되돌릴 수 있다', async () => {
  const size = { 3: [50, 30, 20], 2: [60, 40] }
  localStorage.setItem(CHART, JSON.stringify({ psy: true, pn: 20, ph: 80, pl: 10, size }))
  const others = async () => [await settings(), (chartProps() as unknown as { settings: { size: unknown } }).settings.size]
  const kept = [[true, '20', '80', '10'], size]
  await openChart('/stocks/T00001')
  expect(await others()).toEqual(kept)
  expect(await lines()).toEqual(DEFAULT_LINES)

  await changePeriod(0, '1')
  await change((await openLines()).getByLabelText('20일선 색'), '#123456')
  await reload()
  expect(await lines()).toEqual(['1 #2f9e5b', '20 #123456', ...DEFAULT_LINES.slice(2)])

  // 모두 뺀 것은 손상이 아니다
  for (let left = 4; left > 0; left--) {
    fireEvent.click((await openLines()).getAllByRole('button', { name: '빼기' })[0])
    await settle()
  }
  await reload()
  expect(await lines()).toEqual([])

  await click('기본값으로 되돌리기')
  await reload()
  expect(await lines()).toEqual(DEFAULT_LINES)
  expect(await others()).toEqual(kept)
})

test.each([
  ['0', '기간은 1에서 300 사이로 넣어 주세요.'],
  ['301', '기간은 1에서 300 사이로 넣어 주세요.'],
  ['12.5', '기간은 1에서 300 사이로 넣어 주세요.'],
  ['', '기간은 1에서 300 사이로 넣어 주세요.'],
  ['20', '20은 이미 있는 기간입니다.'],
])('이동평균선의 기간에 "%s"을 넣으면 안내가 나오고, 차트와 저장값은 그대로다', async (value, message) => {
  await openChart('/stocks/T00001')
  await changePeriod(0, '300')
  const before = [JSON.stringify(chartProps()), saved()]

  await changePeriod(0, value)
  expect(screen.getByRole('alert').textContent).toBe(message)
  expect([JSON.stringify(chartProps()), saved()]).toEqual(before)
})

test('이동평균선은 겹치지 않는 기간으로 10개까지 더할 수 있고, 더 넣으려 하면 안내가 나온다', async () => {
  await openChart('/stocks/T00001')
  await openLines()
  for (let count = 5; count <= 10; count++) await click('선 추가')
  const ten = [
    ...DEFAULT_LINES,
    '50 #6b7280', '150 #94a100', '200 #0b7a75', '10 #8a6d3b', '30 #d14b8f', '240 #3d5a80',
  ]
  expect(await lines()).toEqual(ten)

  await click('선 추가')
  expect(screen.getByRole('alert').textContent).toBe('선은 10개까지 넣을 수 있습니다.')
  expect(await lines()).toEqual(ten)
})

test.each([
  ['기간이 범위를 벗어나면', '299', '301'],
  ['기간이 겹치면', '299', '20'],
  ['색이 잘못되면', '#2f9e5b', 'x'],
])('저장된 이동평균선의 %s 선은 기본값으로 보인다', async (_, value, damaged) => {
  await openChart('/stocks/T00001')
  await changePeriod(0, '299')
  const text = localStorage.getItem(CHART)!
  expect(text).toContain(value)
  localStorage.setItem(CHART, text.replace(value, damaged))

  await reload()
  expect(await lines()).toEqual(DEFAULT_LINES)
})
