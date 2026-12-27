import { QueryClient, QueryObserver } from '@tanstack/react-query'
import { afterEach, expect, test, vi } from 'vitest'
import { shouldRetry } from './client.ts'
import {
  candlesQuery,
  leadersQuery,
  sectorCategoriesQuery,
  sectorQuery,
  sectorSeriesQuery,
  sectorsQuery,
  stockQuery,
  stocksQuery,
  tradingDatesQuery,
} from './queries.ts'

const client = new QueryClient({ defaultOptions: { queries: { retry: false } } })

afterEach(() => {
  client.clear()
  vi.unstubAllGlobals()
})

const urlOf = (input: unknown) => new URL(String(input), 'http://localhost')

const DATE = '2025-03-14'
const SPECIAL = '가&나 /?#'
const ENCODED = encodeURIComponent(SPECIAL)

test.each<[string, () => Promise<unknown>, string, Record<string, string>]>([
  [
    'leadersQuery',
    () => client.fetchQuery(leadersQuery({ market: 'KOSPI', tab: 'near', maxGap: 0, date: DATE })),
    '/api/leaders',
    { market: 'KOSPI', tab: 'near', maxGap: '0', date: DATE },
  ],
  [
    'stocksQuery',
    () =>
      client.fetchQuery(
        stocksQuery({
          query: SPECIAL,
          market: 'KOSDAQ',
          sectorId: 1,
          minRs: 80,
          newHigh: true,
          codes: ['T00001', 'T00200'],
          sort: 'closePrice',
          dir: 'asc',
          page: 2,
          date: DATE,
        }),
      ),
    '/api/stocks',
    {
      query: SPECIAL,
      market: 'KOSDAQ',
      sectorId: '1',
      minRs: '80',
      newHigh: 'true',
      codes: 'T00001,T00200',
      sort: 'closePrice',
      dir: 'asc',
      page: '2',
      date: DATE,
    },
  ],
  ['stockQuery', () => client.fetchQuery(stockQuery(SPECIAL)), `/api/stocks/${ENCODED}`, {}],
  [
    'candlesQuery',
    () =>
      client.fetchQuery(
        candlesQuery(SPECIAL, { interval: 'week', from: '2025-01-02', to: DATE, warmup: 0 }),
      ),
    `/api/stocks/${ENCODED}/candles`,
    { interval: 'week', from: '2025-01-02', to: DATE, warmup: '0' },
  ],
  [
    'sectorsQuery',
    () =>
      client.fetchQuery(sectorsQuery({ market: 'ALL', categoryId: 2, change: '1m', date: DATE })),
    '/api/sectors',
    { market: 'ALL', categoryId: '2', change: '1m', date: DATE },
  ],
  [
    'sectorCategoriesQuery',
    () => client.fetchQuery(sectorCategoriesQuery()),
    '/api/sector-categories',
    {},
  ],
  ['tradingDatesQuery', () => client.fetchQuery(tradingDatesQuery()), '/api/trading-dates', {}],
  [
    'sectorQuery',
    () => client.fetchQuery(sectorQuery(1, { market: 'KOSPI', date: DATE })),
    '/api/sectors/1',
    { market: 'KOSPI', date: DATE },
  ],
  [
    'sectorSeriesQuery',
    () =>
      client.fetchQuery(
        sectorSeriesQuery(1, { market: 'ALL', benchmark: 'KOSPI', from: '2025-01-02', to: DATE }),
      ),
    '/api/sectors/1/series',
    { market: 'ALL', benchmark: 'KOSPI', from: '2025-01-02', to: DATE },
  ],
])('%s는 문서의 주소로 요청하고 취소를 fetch까지 전달한다', async (_, run, pathname, params) => {
  const fetchMock = vi.fn<typeof fetch>(() => new Promise(() => {}))
  vi.stubGlobal('fetch', fetchMock)

  const result = run().catch(() => {})
  await vi.waitFor(() => expect(fetchMock).toHaveBeenCalledTimes(1))

  const [input, init] = fetchMock.mock.calls[0]
  expect(urlOf(input).pathname).toBe(pathname)
  expect(Object.fromEntries(urlOf(input).searchParams)).toEqual(params)

  expect(init?.signal?.aborted).toBe(false)
  await client.cancelQueries()
  expect(init?.signal?.aborted).toBe(true)
  await result
})

test.each<[string, (date?: string) => { queryKey: readonly unknown[] }, () => Promise<unknown>]>([
  ['leadersQuery', (date) => leadersQuery({ date }), () => client.fetchQuery(leadersQuery({}))],
  ['stocksQuery', (date) => stocksQuery({ date }), () => client.fetchQuery(stocksQuery({}))],
  ['sectorsQuery', (date) => sectorsQuery({ date }), () => client.fetchQuery(sectorsQuery({}))],
  ['sectorQuery', (date) => sectorQuery(1, { date }), () => client.fetchQuery(sectorQuery(1, {}))],
])('%s는 date마다 캐시 키가 다르고, 생략하면 주소에 date가 없다', async (_, query, runWithoutDate) => {
  const keys = [query(), query('2025-03-13'), query(DATE)].map((q) => JSON.stringify(q.queryKey))
  expect(new Set(keys).size).toBe(3)

  const fetchMock = vi.fn<typeof fetch>(async () =>
    Response.json({ success: true, asOf: DATE, data: {} }),
  )
  vi.stubGlobal('fetch', fetchMock)
  await runWithoutDate()
  expect(urlOf(fetchMock.mock.calls[0][0]).searchParams.has('date')).toBe(false)
})

test('앞 날짜의 응답이 늦게 와도 새 날짜의 결과를 덮지 않는다', async () => {
  const [dateA, dateB] = ['2025-03-13', DATE]
  const arrive = new Map<string, () => void>()
  // 취소를 무시하고 늦게라도 응답하는 서버를 흉내 낸다
  vi.stubGlobal('fetch', (input: unknown) => {
    const date = urlOf(input).searchParams.get('date') ?? ''
    return new Promise<Response>((resolve) => {
      arrive.set(date, () =>
        resolve(Response.json({ success: true, asOf: date, data: { from: date } })),
      )
    })
  })
  const resultB = { asOf: dateB, data: { from: dateB } }

  const observer = new QueryObserver(client, leadersQuery({ date: dateA }))
  const unsubscribe = observer.subscribe(() => {})
  await vi.waitFor(() => expect(arrive.has(dateA)).toBe(true))
  observer.setOptions(leadersQuery({ date: dateB }))
  await vi.waitFor(() => expect(arrive.has(dateB)).toBe(true))

  arrive.get(dateB)?.()
  await vi.waitFor(() => expect(observer.getCurrentResult().data).toEqual(resultB))
  arrive.get(dateA)?.()
  await new Promise((resolve) => setTimeout(resolve, 20))

  expect(observer.getCurrentResult().data).toEqual(resultB)
  expect(client.getQueryData(leadersQuery({ date: dateB }).queryKey)).toEqual(resultB)
  unsubscribe()
})

const failBody = (code: string) => JSON.stringify({ success: false, error: { code, message: '오류' } })

test.each<[string, number, () => Promise<Response>]>([
  ['400 실패 응답', 1, async () => new Response(failBody('COMMON-001'), { status: 400 })],
  ['404 실패 응답', 1, async () => new Response(failBody('STOCK-001'), { status: 404 })],
  ['네트워크 실패', 4, () => Promise.reject(new TypeError('Failed to fetch'))],
  ['502 HTML', 4, async () => new Response('<html></html>', { status: 502 })],
])('%s이면 모두 %i번 요청한다', async (_, times, impl) => {
  const fetchMock = vi.fn<typeof fetch>(impl)
  vi.stubGlobal('fetch', fetchMock)
  const retrying = new QueryClient({
    defaultOptions: { queries: { retry: shouldRetry, retryDelay: 0 } },
  })

  // fetchQuery는 기본 옵션의 retry를 따른다
  await expect(retrying.fetchQuery(leadersQuery({}))).rejects.toThrow()
  expect(fetchMock).toHaveBeenCalledTimes(times)
  retrying.clear()
})
