import { QueryClient } from '@tanstack/react-query'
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

const failBody = (code: string) => JSON.stringify({ success: false, error: { code, message: '오류' } })

test.each<[string, number, () => Promise<Response>]>([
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
