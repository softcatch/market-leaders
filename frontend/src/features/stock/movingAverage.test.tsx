import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { act, cleanup, fireEvent, render, screen, within } from '@testing-library/react'
import { createMemoryRouter } from 'react-router'
import { RouterProvider } from 'react-router/dom'
import { afterEach, beforeEach, expect, test, vi } from 'vitest'
import { mockResponse } from '../../shared/api/mock.ts'
import type { Candle } from '../../shared/api/types.ts'
import { StockDetailPage } from './StockDetailPage.tsx'

// jsdom은 canvas를 그리지 못하므로 라이브러리에 넘긴 선만 기록한다. 나머지 기능은 아무 일도 하지 않는다
type Point = { time: string; value: number }
type Series = { type: string; pane: number; color: string; data: Point[] }
const drawn = vi.hoisted(() => ({ series: [] as unknown[] }))
vi.mock('lightweight-charts', () => {
  const quiet = (known: object) =>
    new Proxy(known, { get: (target, key) => Reflect.get(target, key) ?? (() => undefined) })
  const createChart = () => {
    const handles = new Map<unknown, Series>()
    const scale = quiet({ getVisibleLogicalRange: () => null, timeToCoordinate: () => null })
    return quiet({
      panes: () => [],
      timeScale: () => scale,
      addSeries: (type: string, { color = '' }: { color?: string }, pane = 0) => {
        const series: Series = { type, pane, color, data: [] }
        const handle = quiet({
          setData: (data: Point[]) => void (series.data = data),
          data: () => series.data,
          applyOptions: (options: { color?: string }) => void Object.assign(series, { color: options.color ?? series.color }),
          priceScale: () => quiet({}),
          createPriceLine: () => quiet({}),
        })
        handles.set(handle, series)
        drawn.series.push(series)
        return handle
      },
      removeSeries: (handle: unknown) => void (drawn.series = drawn.series.filter((item) => item !== handles.get(handle))),
    })
  }
  return { createChart, CandlestickSeries: 'candle', HistogramSeries: 'histogram', LineSeries: 'line', BaselineSeries: 'baseline' }
})

// 종가가 하루에 1원씩 올라, n일 평균은 그날 종가보다 (n - 1) / 2원 낮다
const FROM = '2025-12-24' // 처음 보이는 봉
const history = (count: number): Candle[] => {
  const dates: string[] = []
  for (let time = Date.parse('2026-12-24'); dates.length < count; time -= 86_400_000) {
    if (new Date(time).getUTCDay() % 6 !== 0) dates.unshift(new Date(time).toISOString().slice(0, 10))
  }
  return dates.map((date, i) => ({
    date, openPrice: 1000 + i, highPrice: 1000 + i, lowPrice: 1000 + i, closePrice: 1000 + i, volume: 10, highDate: date, lowDate: date,
  }))
}
let all: Candle[]
let warmups: (string | null)[]

beforeEach(() => {
  all = history(700)
  warmups = []
  drawn.series = []
  vi.stubGlobal('ResizeObserver', class { observe() {} disconnect() {} })
  Object.defineProperty(document, 'fonts', { configurable: true, value: { ready: Promise.resolve() } })
  vi.stubGlobal('fetch', async (input: unknown) => {
    const url = new URL(String(input), 'http://localhost')
    if (!url.pathname.endsWith('/candles')) return Response.json(mockResponse(url).body)
    const { searchParams: p } = url
    warmups.push(p.get('warmup'))
    const start = all.findIndex(({ date }) => date >= (p.get('from') ?? ''))
    const candles = all.slice(Math.max(0, start - Number(p.get('warmup') ?? 120)))
    return Response.json({ success: true, asOf: '2026-12-24', data: { candles } })
  })
})
afterEach(() => {
  cleanup()
  vi.unstubAllGlobals()
  Reflect.deleteProperty(document, 'fonts')
  localStorage.clear()
})

const settle = () => act(() => new Promise<void>((resolve) => setTimeout(resolve, 20)))
const openMenu = async () => {
  const router = createMemoryRouter([{ path: '/stocks/:code', Component: StockDetailPage }], {
    initialEntries: ['/stocks/T00001'],
  })
  render(
    <QueryClientProvider client={new QueryClient({ defaultOptions: { queries: { retry: false } } })}>
      <RouterProvider router={router} />
    </QueryClientProvider>,
  )
  await screen.findByText('이동평균선', { selector: 'span' })
  await settle()
  fireEvent.click(screen.getByRole('button', { name: '이동평균선' }))
  return within(screen.getByRole('region', { name: '이동평균선 설정' }))
}
const enter = async (field: HTMLElement, value: string) => {
  fireEvent.change(field, { target: { value } })
  fireEvent.blur(field)
  await settle()
}
const priceLines = () => (drawn.series as Series[]).filter(({ type, pane }) => type === 'line' && pane === 0)
// 그려진 선의 [기간, 색]. 기간은 마지막 값에서 거꾸로 구한다
const lines = () =>
  priceLines()
    .map(({ color, data }) => [(all.at(-1)!.closePrice - data.at(-1)!.value) * 2 + 1, color] as const)
    .sort(([a], [b]) => a - b)
const legend = () => screen.getByText('이동평균선', { selector: 'span' }).parentElement!

test('이동평균선을 빼고 더하고 기간과 색을 바꾸면 차트의 선과 왼쪽 위 값이 바로 바뀐다', async () => {
  const menu = await openMenu()
  expect(lines()).toEqual([[5, '#2f9e5b'], [20, '#d6343c'], [60, '#ee8a2b'], [120, '#7b3fb0']])

  fireEvent.click(menu.getAllByRole('button', { name: '빼기' })[1])
  await settle()
  fireEvent.click(menu.getByRole('button', { name: '선 추가' }))
  await settle()
  await enter(menu.getAllByLabelText('기간')[0], '7')
  await enter(menu.getByLabelText('60일선 색'), '#123456')

  expect(lines()).toEqual([[7, '#2f9e5b'], [50, '#3d5a80'], [60, '#123456'], [120, '#7b3fb0']])
  expect([...legend().querySelectorAll('i')].map((period) => period.textContent).sort()).toEqual(['120', '50', '60', '7'])
})

test.each([
  ['앞선 봉이 넉넉하면 보이는 첫 봉부터', 700],
  ['앞선 봉이 100개쯤이면 300번째 봉부터', 362],
  ['봉이 300개가 안 되면 그리지 않고 값은 "-"로', 299],
])('300일선은 %s 보인다', async (_, count) => {
  all = history(count)
  const menu = await openMenu()
  await enter(menu.getAllByLabelText('기간')[3], '300')

  const expected = all
    .slice(299)
    .filter(({ date }) => date >= FROM)
    .map(({ date, closePrice }) => ({ time: date, value: closePrice - 149.5 }))
  expect(priceLines().find(({ color }) => color === '#7b3fb0')?.data).toEqual(expected)
  expect(legend().textContent).toMatch(count < 300 ? /300-$/ : /300[\d,]+원$/)
  // 기간을 바꿔도 다시 받지 않는다
  expect(warmups).toEqual(['300'])
})
