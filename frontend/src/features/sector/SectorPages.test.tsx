import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { act, cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react'
import { createMemoryRouter, Outlet } from 'react-router'
import { RouterProvider } from 'react-router/dom'
import { afterEach, beforeEach, expect, test, vi } from 'vitest'
import { mockResponse } from '../../shared/api/mock.ts'
import type { SectorDetail, SectorList, SectorSeries, StockList, TradingDates } from '../../shared/api/types.ts'
import { rate } from '../../shared/format.ts'
import { save } from '../../shared/storage.ts'
import { SectorDetailPage } from './SectorDetailPage.tsx'
import { SectorListPage } from './SectorListPage.tsx'

// jsdom은 차트를 그리지 못하므로 차트 라이브러리가 받은 선만 본다. 나머지 기능은 불러도 아무 일도 하지 않는다
type Point = { time: string; value?: number }
type Hover = (param: unknown) => void
const charts = vi.hoisted(() => new Set<{ lines: Map<unknown, unknown[]>; hovers: Set<unknown> }>())
vi.mock('lightweight-charts', async (original) => {
  const stub = (known: Record<string, unknown> = {}): unknown =>
    new Proxy(() => {}, {
      get: (_, key) => (key === 'then' || typeof key === 'symbol' ? undefined : (known[key] ?? stub())),
      apply: () => stub(),
    })
  const createChart = () => {
    const chart = { lines: new Map<unknown, unknown[]>(), hovers: new Set<unknown>() }
    charts.add(chart)
    return stub({
      addSeries: () => {
        const series = stub({ setData: (data: unknown[]) => chart.lines.set(series, data) })
        return series
      },
      removeSeries: (series: unknown) => chart.lines.delete(series),
      subscribeCrosshairMove: (hover: unknown) => chart.hovers.add(hover),
      unsubscribeCrosshairMove: (hover: unknown) => chart.hovers.delete(hover),
      remove: () => charts.delete(chart),
    })
  }
  return { ...(await original<object>()), createChart }
})
// 지금 화면에 있는 선. 값이 없는 날은 뺀다
const lines = () =>
  [...charts]
    .flatMap((chart) => [...chart.lines.values()] as Point[][])
    .map((line) => line.flatMap(({ time, value }) => (value === undefined ? [] : [{ time, value }])))
    .filter((line) => line.length > 0)
const lastDays = () => lines().map((line) => line.at(-1)!.time)
const hover = (time: string) =>
  act(() => {
    for (const chart of charts) {
      const seriesData = new Map([...chart.lines].map(([s, line]) => [s, (line as Point[]).find((p) => p.time === time)]))
      for (const listener of chart.hovers) (listener as Hover)({ time, point: { x: 100, y: 100 }, seriesData })
    }
  })

let requests: URL[] = []
// 가짜 응답의 data를 조건에 맞게 바꾼다
let patch: (url: URL, data: never) => unknown
let failing: (url: URL) => boolean
// 있으면 응답의 asOf를 이 날짜로 바꾼다
let asOf: string | undefined
// 참이면 answer를 부를 때까지 답하지 않는다. 취소도 무시한다
let holding: boolean
let held: { url: URL; answer: () => void }[] = []
// 답했거나 곧 답할 요청 중 화면이 본문을 아직 다 읽지 않은 것. 답을 미룬 요청은 answer를 부를 때 들어온다
let unread = new Set<URL>()

beforeEach(() => {
  requests = []
  patch = (_, data) => data
  failing = () => false
  asOf = undefined
  holding = false
  held = []
  unread = new Set()
  vi.stubGlobal('fetch', async (input: unknown) => {
    const url = new URL(String(input), 'http://localhost')
    requests.push(url)
    if (!holding) unread.add(url)
    const failed = failing(url)
    const { status, body } = mockResponse(url) as { status: number; body: { data: never } }
    const answer = failed
      ? Response.json({ success: false, error: { code: 'TEST-500', message: '지어낸 오류' } }, { status: 500 })
      : Response.json(status === 200 ? { ...body, ...(asOf && { asOf }), data: patch(url, body.data) } : body, { status })
    const read = answer.text.bind(answer)
    answer.text = () => read().finally(() => unread.delete(url))
    if (holding) await new Promise<void>((resolve) => held.push({ url, answer: resolve }))
    return answer
  })
})

afterEach(() => {
  cleanup()
  charts.clear()
  vi.unstubAllGlobals()
  save('ml.market', 'ALL')
  localStorage.clear()
})

// 정한 시간이 아니라, 답한 응답을 화면이 모두 읽고 그 결과로 새 요청도 보내지 않을 때까지 기다린다.
// 늦은 응답도 처리가 끝난 뒤를 보게 된다. 읽은 결과는 setTimeout(0)을 거쳐 화면에 나오므로 조용한 차례를 두 번 본다
const settle = async () => {
  for (let quiet = 0; quiet < 2; ) {
    const sent = requests.length
    await act(() => new Promise<void>((resolve) => setTimeout(resolve)))
    quiet = unread.size === 0 && requests.length === sent ? quiet + 1 : 0
  }
}
const answer = (wanted: (url: URL) => boolean = () => true) => {
  const answering = held.filter(({ url }) => wanted(url))
  held = held.filter((request) => !answering.includes(request))
  for (const request of answering) {
    unread.add(request.url)
    request.answer()
  }
  return settle()
}

// 앱의 Layout 대신 초점을 받을 main만 둔다
const routes = [
  {
    element: (
      <main tabIndex={-1}>
        <Outlet />
      </main>
    ),
    children: [
      { path: '/sectors', Component: SectorListPage },
      { path: '/sectors/:id', Component: SectorDetailPage },
    ],
  },
]
const open = async (path: string) => {
  render(
    <QueryClientProvider client={new QueryClient({ defaultOptions: { queries: { retry: false } } })}>
      <RouterProvider router={createMemoryRouter(routes, { initialEntries: [path] })} />
    </QueryClientProvider>,
  )
  await settle()
}

const click = async (name: string, group?: string) => {
  const scope = group ? within(screen.getByRole('group', { name: group })) : screen
  fireEvent.click(scope.getByRole('button', { name }))
  await settle()
}
const market = (name: string) => click(name, '시장')
const sortBy = async (header: string | RegExp) => {
  fireEvent.click(within(screen.getByRole('columnheader', { name: header })).getByRole('button'))
  await settle()
}
const pressed = (group: string) =>
  within(screen.getByRole('group', { name: group }))
    .getAllByRole('button')
    .filter((button) => button.getAttribute('aria-pressed') === 'true')
    .map((button) => button.textContent)
const text = () => screen.getByRole('main').textContent
const rows = () => screen.getAllByRole('row').slice(1)
const names = () => rows().map((row) => row.textContent!.match(/조선|방산|반도체|수처리/)![0])
const cells = (row: HTMLElement) => within(row).getAllByRole('cell').map((cell) => cell.textContent!.trim())
const rowOf = (sector: string) => screen.getByRole('link', { name: sector }).closest('tr')!
const hrefs = (name: string) => screen.queryAllByRole('link', { name }).map((link) => link.getAttribute('href'))
// 요약값. 숨기면 빈 객체다
const facts = () =>
  Object.fromEntries(
    screen.queryAllByRole('term').map((dt) => [dt.textContent, dt.nextElementSibling!.textContent!.replace(/\s/g, '')]),
  )

const isList = ({ pathname }: URL) => pathname === '/api/sectors'
const isDetail = ({ pathname }: URL) => /^\/api\/sectors\/\d+$/.test(pathname)
const isSeries = ({ pathname }: URL) => pathname.endsWith('/series')
const isStocks = ({ pathname }: URL) => pathname === '/api/stocks'

test('시장을 바꾸면 순위, 종목 수, 등락률, 그룹 RS가 그 시장의 응답으로 바뀌고, 이전 시장의 늦은 응답이 덮지 않는다', async () => {
  const change = { KOSPI: { stockCount: 8, changeRate: 5.55, rs: 66, rank: 6 }, KOSDAQ: { stockCount: 4, changeRate: -3.21, rs: 44, rank: 7 } }
  patch = (url, data: SectorList) => {
    const values = change[url.searchParams.get('market') as keyof typeof change]
    return isList(url) && values ? { sectors: data.sectors.slice(0, 1).map((s) => ({ ...s, ...values })) } : data
  }
  await open('/sectors')
  const shown = () => {
    const [rank, name, , changeRate, rs] = cells(rowOf('조선'))
    return [rank, name.match(/\d+종목( \(.*?\))?/)?.[0], changeRate, rs]
  }
  expect(shown()).toEqual(['1', '12종목 (코스피 8, 코스닥 4)', '+2.35%', '99'])

  holding = true
  await market('코스피')
  await market('코스닥')
  await answer(({ searchParams }) => searchParams.get('market') === 'KOSDAQ')
  const kosdaq = ['7', '4종목', '−3.21%', '44']
  expect(shown()).toEqual(kosdaq)
  await answer()
  expect(shown()).toEqual(kosdaq)
})

test('대분류를 골라도 순위는 전체 산업군 기준 그대로다', async () => {
  await open('/sectors')
  const { value } = screen.getByRole<HTMLOptionElement>('option', { name: '정보기술' })
  fireEvent.change(screen.getByRole('combobox', { name: '대분류' }), { target: { value } })
  await settle()
  expect(names()).toEqual(['반도체'])
  expect(cells(rows()[0])[0]).toBe('3')
})

test('처음에는 그룹 RS가 높은 순이고, 3종목 미만인 산업군은 어떤 열로 정렬해도 맨 뒤에서 그룹 RS와 순위가 "-"다', async () => {
  await open('/sectors')
  expect(names()).toEqual(['조선', '방산', '반도체', '수처리'])
  expect(text()).toContain('종목이 3개 미만인 산업군은 그룹 RS와 순위를 매기지 않습니다.')

  // 열 제목을 처음 눌렀을 때의 순서. 다시 누르면 순위가 있는 산업군만 뒤집힌다
  const orders: [string | RegExp, string[]][] = [
    ['순위', ['조선', '방산', '반도체']],
    ['산업군', ['반도체', '방산', '조선']],
    ['대표 종목', ['조선', '방산', '반도체']],
    ['등락률', ['조선', '방산', '반도체']],
    ['그룹 RS', ['조선', '방산', '반도체']],
    [/순위 변화$/, ['방산', '조선', '반도체']],
    ['신고가 비율', ['조선', '방산', '반도체']],
  ]
  for (const [header, order] of orders) {
    for (const expected of [order, order.toReversed()]) {
      await sortBy(header)
      expect(names(), String(header)).toEqual([...expected, '수처리'])
      const last = cells(rows()[3])
      expect([last[0], last[4]]).toEqual(['-', '-'])
    }
  }
})

test('지난 날짜에서도 산업군 줄은 눌리고, 상장폐지된 대표 종목만 흐리고 링크가 없다. 휴장일이면 asOf를 알리고 링크에 date가 남는다', async () => {
  // 2026-10-09는 가짜 거래일의 휴장일이다
  await open('/sectors?date=2026-10-09')
  expect(text()).toContain('2026년 10월 9일은 휴장일이라 2026년 10월 8일 결과')
  expect(new Set(hrefs('달빛중공업'))).toEqual(new Set(['/stocks/T00001?date=2026-10-09']))

  const row = rowOf('수처리')
  expect([...row.classList]).toEqual(['off'])
  // 링크는 산업군 하나뿐이고 그 밖에 초점을 받는 것이 없다
  expect([...row.querySelectorAll('a, button, [tabindex]')].map((el) => el.getAttribute('href'))).toEqual([
    '/sectors/27?date=2026-10-09',
  ])
  const topNames = within(row).getAllByText('옛샘정수')
  expect(topNames.every((name) => name.classList.contains('endn'))).toBe(true)
  expect(row.textContent).not.toContain('상장폐지')

  await click('최근 날짜로')
  expect(new Set(hrefs('여울워터'))).toEqual(new Set(['/stocks/T00360']))
})

test('순위 변화는 ▲, ▼, "변동 없음", "-"로 보이고, 기간을 바꾸면 그 기간의 값이 된다', async () => {
  const past: Record<string, (number | null)[]> = { '1w': [1, -2, 0, null], '3m': [0, 4, null, null], '6m': [null, null, -5, null] }
  patch = (url, data: SectorList) => {
    const values = past[url.searchParams.get('change') ?? '']
    return isList(url) && values ? { sectors: data.sectors.map((s, i) => ({ ...s, rankChange: values[i] })) } : data
  }
  await open('/sectors')
  const changes = () => rows().map((row) => cells(row)[5])
  expect(pressed('순위 변화 기간')).toEqual(['1개월'])
  expect(changes()).toEqual(['변동 없음', '▲ 3', '▼ 1', '-'])
  for (const [period, expected] of [
    ['1주', ['▲ 1', '▼ 2', '변동 없음', '-']],
    ['3개월', ['변동 없음', '▲ 4', '-', '-']],
    ['6개월', ['-', '-', '▼ 5', '-']],
  ] as const) {
    await click(period, '순위 변화 기간')
    expect(changes()).toEqual(expected)
  }
})

test('산업군이 하나도 없으면 시안의 안내 문구가 보인다', async () => {
  patch = (url, data) => (isList(url) ? { sectors: [] } : data)
  await open('/sectors')
  expect(text()).toContain('이 시장에는 해당하는 산업군이 없습니다. 시장을 전체로 바꿔 보세요.')
})

test('상세의 요약값은 응답의 개수로 비율을 구하고, 비교 지수는 시장을 따라 바뀌며 직접 고를 수도 있다', async () => {
  // 두 비교 지수의 모양을 다르게 해 어느 쪽을 그렸는지 구분한다
  patch = (url, data: SectorSeries) =>
    isSeries(url) && url.searchParams.get('benchmark') === 'KOSDAQ'
      ? { points: data.points.map((p, i) => ({ ...p, benchmarkValue: 2000 - i })) }
      : data
  await open('/sectors/1')
  expect(screen.getByRole('heading', { level: 1 }).textContent).toBe('조선')
  expect(text()).toContain('산업재, 12종목 (코스피 8, 코스닥 4)')
  expect(text()).toContain(
    '그룹 지수는 소속 종목 등락률의 단순 평균을 이어 만들었습니다. 과거에도 지금의 산업군 분류를 적용했습니다.',
  )
  expect(facts()).toEqual({
    등락률: '+2.35%', '그룹 RS': '99', 순위: '1위3개중,1개월전보다변동없음', '신고가 비율': '33%4종목',
    '평균 대비 거래량': '1.6배중앙값', '50일선 위 종목': '75%9종목',
  })

  const benchmark = () => [pressed('비교 지수')[0], lines().some((line) => line.every((p, i) => !i || p.value < line[i - 1].value))]
  const KOSPI = ['코스피', false]
  const KOSDAQ = ['코스닥', true]
  expect(benchmark()).toEqual(KOSPI)
  await click('코스닥', '비교 지수')
  expect(benchmark()).toEqual(KOSDAQ)
  await market('코스피')
  expect(benchmark()).toEqual(KOSPI)
  await market('코스닥')
  expect(benchmark()).toEqual(KOSDAQ)
  await click('코스피', '비교 지수')
  expect(benchmark()).toEqual(KOSPI)
  await market('전체')
  expect(benchmark()).toEqual(KOSPI)
})

test('조회 기간을 바꾸면 두 선의 첫 값이 모두 100이고, 마우스를 올리면 첫날부터 그날까지의 두 등락률이 보인다', async () => {
  let points: SectorSeries['points'] = []
  patch = (url, data: SectorSeries) => {
    if (!isSeries(url)) return data
    // 처음 며칠은 이 시장에 소속 종목이 없었다
    points = data.points.map((p, i) => (i < 5 ? { ...p, indexValue: null } : p))
    return { points }
  }
  await open('/sectors/1')
  expect(pressed('조회 기간')).toEqual(['6개월'])

  // 가짜 거래일은 3년보다 짧아 3년과 전체는 모두 그린다
  for (const [period, days] of [['3개월', 63], ['6개월', 126], ['1년', 252], ['3년', Infinity], ['전체', Infinity]] as const) {
    await click(period, '조회 기간')
    const drawn = lines()
    expect(drawn, period).toHaveLength(2)
    for (const line of drawn) {
      expect(line[0].value).toBeCloseTo(100)
      expect(line.every(({ value }) => value > 0)).toBe(true)
      expect(line.at(-1)!.time).toBe('2026-12-24')
      // 첫날을 뺀 거래일 수인지는 문서에 없어 하루 차이는 둘 다 받는다
      if (days < Infinity) expect([days, days + 1]).toContain(line.length)
      else expect(line.length).toBeGreaterThan(400)
    }
  }

  await click('3개월', '조회 기간')
  const first = points.find(({ date }) => date === lines()[0][0].time)!
  const day = points.at(-20)!
  hover(day.date)
  const legend = text()!.replace(/\s/g, '')
  expect(legend).toContain(`조선${rate((day.indexValue! / first.indexValue! - 1) * 100)}`)
  expect(legend).toContain(`코스피${rate((day.benchmarkValue / first.benchmarkValue - 1) * 100)}`)
})

test('고른 시장에 소속 종목이 없으면 요약값을 숨기고 안내 문구를 보여준다', async () => {
  patch = (url, data: SectorDetail) =>
    isDetail(url) && url.searchParams.get('market') === 'KOSPI'
      ? { ...data, stockCount: 0, kospiCount: 0, changeRate: null, rs: null, rank: null, rankChange: null, newHighCount: 0, volumeRatio: null, aboveMa50Count: 0 }
      : data
  await open('/sectors/27')
  expect(Object.keys(facts())).toHaveLength(6)
  await market('코스피')
  expect(facts()).toEqual({})
  expect(text()).toContain('이 산업군에는 코스피 종목이 없습니다. 시장을 전체로 바꿔 보세요.')
  expect(text()).not.toContain('NaN')
})

test('날짜를 빠르게 바꿔도 요약값, 차트, 소속 종목이 모두 마지막에 고른 날짜이고, 받는 동안 휴장일이라고 알리지 않는다', async () => {
  const dateOf = (url: URL) => url.searchParams.get(isSeries(url) ? 'to' : 'date') ?? ''
  const day = (url: URL) => Number(dateOf(url).slice(-2))
  patch = (url, data) => {
    if (isDetail(url) && dateOf(url)) return { ...(data as SectorDetail), rs: day(url) }
    if (!isStocks(url) || !dateOf(url)) return data
    const list = data as StockList
    return { ...list, stocks: list.stocks.map((s) => ({ ...s, closePrice: day(url) * 1000 })) }
  }
  await open('/sectors/1')
  holding = true
  await click('이전 거래일')
  await click('이전 거래일')
  expect(text()).not.toContain('휴장일')

  const check = () => {
    expect(facts()['그룹 RS']).toBe('22')
    expect(text()).toContain('22,000')
    expect(lastDays()).toEqual(['2026-12-22', '2026-12-22'])
  }
  // 앞 응답을 봐야 다음을 요청하는 화면도 끝까지 받는다
  const isLast = (url: URL) => dateOf(url) !== '2026-12-23'
  for (let i = 0; i < 3; i++) await answer(isLast)
  check()
  await answer()
  check()
})

test('상세를 열어 둔 사이 새 기준일이 공개된 뒤 비교 지수만 바꿔도 날짜 칸, 요약값, 차트, 소속 종목이 모두 새 기준일이 된다', async () => {
  patch = (url, data) => {
    const day = Number(asOf!.slice(-2))
    if (url.pathname === '/api/trading-dates') return { dates: (data as TradingDates).dates.filter((d) => d <= asOf!) }
    if (isDetail(url)) return { ...(data as SectorDetail), rs: day }
    if (isSeries(url)) return { points: (data as SectorSeries).points.filter((p) => p.date <= asOf!) }
    const list = data as StockList
    return { ...list, stocks: list.stocks.map((s) => ({ ...s, closePrice: day * 1000 })) }
  }
  const shown = () => ({
    날짜: screen.getByRole<HTMLInputElement>('textbox', { name: /기준 날짜/ }).value,
    요약값: facts()['그룹 RS'],
    차트: lastDays(),
    종목: [...new Set(text()!.match(/2[34],000/g))],
  })
  asOf = '2026-12-23'
  await open('/sectors/1')
  expect(shown()).toEqual({ 날짜: '2026.12.23', 요약값: '23', 차트: ['2026-12-23', '2026-12-23'], 종목: ['23,000'] })

  asOf = '2026-12-24'
  await click('코스닥', '비교 지수')
  await waitFor(() =>
    expect(shown()).toEqual({ 날짜: '2026.12.24', 요약값: '24', 차트: ['2026-12-24', '2026-12-24'], 종목: ['24,000'] }),
  )
})

test('지난 날짜의 소속 종목은 그날의 응답으로 신규 상장과 상장폐지를 표시하고 RS순이며, 차트는 앞 거래일에서 끝난다', async () => {
  // 여울워터는 최근에는 RS가 있지만 그날은 없었다
  patch = (url, data: StockList) =>
    isStocks(url) && url.searchParams.has('date')
      ? { ...data, stocks: data.stocks.map((s) => (s.code === 'T00360' ? { ...s, rs: null } : s)) }
      : data
  await open('/sectors/27?date=2026-10-09')
  expect(text()).toContain('2026년 10월 9일은 휴장일이라 2026년 10월 8일 결과')
  expect(lastDays()).toEqual(['2026-10-08', '2026-10-08'])
  expect(hrefs('여울워터')).toEqual(['/stocks/T00360?date=2026-10-09'])
  expect(screen.queryByRole('columnheader', { name: '산업군' })).toBeNull()

  const marks = () => rows().map((row) => row.textContent!.match(/여울워터|옛샘정수|신규 상장|상장폐지/g))
  const delisted = ['옛샘정수', '상장폐지']
  const fresh = ['여울워터', '신규 상장']
  expect(marks()).toEqual([delisted, fresh])
  await sortBy('현재가')
  expect(marks()).toEqual([fresh, delisted])

  await click('최근 날짜로')
  expect(marks()).toEqual([['여울워터']])
})

test.each([
  ['산업군 목록', '/sectors', isList, () => screen.queryAllByRole('row').length],
  ['상세의 요약값', '/sectors/1', isDetail, () => Object.keys(facts()).length],
  ['상세의 차트', '/sectors/1', isSeries, () => lines().length],
  ['상세의 소속 종목', '/sectors/1', isStocks, () => hrefs('달빛중공업').length],
] as const)(
  '날짜나 시장을 바꾼 뒤 %s 요청이 실패하면 제목은 남고 이전 결과가 사라지며, "다시 시도"를 눌러도 초점을 잃지 않는다',
  async (_, path, target, shown) => {
    await open(path)
    const title = () => screen.getByRole('heading', { level: 1 }).textContent
    const before = title()
    for (const change of [() => click('이전 거래일'), () => market('코스피')]) {
      expect(shown()).toBeGreaterThan(0)
      failing = target
      await change()
      expect(screen.getByRole('alert').textContent).toContain('데이터를 불러오지 못했습니다.')
      expect(shown()).toBe(0)
      expect(title()).toBe(before)

      failing = () => false
      holding = true
      const retry = screen.getByRole('button', { name: '다시 시도' })
      act(() => retry.focus())
      await click('다시 시도')
      expect(text()).toContain('불러오는 중입니다.')
      expect(screen.queryByRole('alert')).toBeNull()
      expect(document.activeElement).toBe(screen.getByRole('main'))
      holding = false
      await answer()
      await waitFor(() => expect(shown()).toBeGreaterThan(0))
    }
  },
)

test.each([
  ['요약값', isDetail],
  ['차트', isSeries],
  ['소속 종목', isStocks],
] as const)('없는 산업군은 %s 응답이 먼저 와도 "다시 시도" 없이 "볼 수 없는 산업군입니다."만 보인다', async (_, first) => {
  holding = true
  await open('/sectors/999')
  // 나머지 요청은 거래일 목록을 받은 뒤에 나간다
  await answer(({ pathname }) => pathname === '/api/trading-dates')
  expect(held.some(({ url }) => first(url))).toBe(true)
  await answer(first)
  expect(screen.queryByRole('button', { name: '다시 시도' })).toBeNull()
  await answer()
  expect(text()).toBe('볼 수 없는 산업군입니다.')
})
