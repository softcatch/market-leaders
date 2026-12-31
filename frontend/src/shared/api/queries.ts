import { queryOptions } from '@tanstack/react-query'
import { get, type Params, post } from './client.ts'
import type {
  Candles,
  Leaders,
  Market,
  MarketFilter,
  SectorCategories,
  SectorDetail,
  SectorList,
  SectorSeries,
  StockDetail,
  StockList,
  StockSort,
  TradingDates,
} from './types.ts'

// 주소와 요청 값을 모두 캐시 키에 넣어, date가 다르면 다른 캐시가 된다
const query = <T>(path: string, params: Params = {}) =>
  queryOptions({
    queryKey: [path, params],
    queryFn: ({ signal }) => get<T>(path, params, signal),
  })

const stockPath = (code: string) => `/api/stocks/${encodeURIComponent(code)}`

export const leadersQuery = (params: {
  market?: MarketFilter
  tab?: 'breakout' | 'near'
  maxGap?: number
  date?: string
}) => query<Leaders>('/api/leaders', params)

export const stocksQuery = (params: {
  query?: string
  market?: MarketFilter
  sectorId?: number
  minRs?: number
  newHigh?: boolean
  codes?: string[]
  sort?: StockSort
  dir?: 'asc' | 'desc'
  page?: number
  date?: string
}) => query<StockList>('/api/stocks', params)

// 조건의 모양은 features/stock/screenConditions.ts가 정한다
export const screenerQuery = (
  body: Record<string, unknown> & {
    market?: MarketFilter
    date?: string
    sort?: StockSort
    dir?: 'asc' | 'desc'
    page?: number
  },
) =>
  queryOptions({
    queryKey: ['/api/screener', body],
    queryFn: ({ signal }) => post<StockList>('/api/screener', body, signal),
  })

export const stockQuery = (code: string) => query<StockDetail>(stockPath(code))

export const candlesQuery = (
  code: string,
  params: { interval?: 'day' | 'week' | 'month' | 'year'; from?: string; to?: string; warmup?: number },
) => query<Candles>(`${stockPath(code)}/candles`, params)

export const sectorsQuery = (params: {
  market?: MarketFilter
  categoryId?: number
  change?: '1w' | '1m' | '3m' | '6m'
  date?: string
}) => query<SectorList>('/api/sectors', params)

export const sectorCategoriesQuery = () => query<SectorCategories>('/api/sector-categories')

export type SectorGroup = { name: string; sectors: SectorList['sectors'] }

// 산업군 목록에는 대분류가 없어 대분류마다 한 번씩 받는다. 요청이 많으므로 한 번 받은 것을 계속 쓴다
export const sectorGroupsQuery = () =>
  queryOptions({
    queryKey: ['sector-groups'],
    queryFn: async ({ signal }): Promise<SectorGroup[]> => {
      const { data } = await get<SectorCategories>('/api/sector-categories', {}, signal)
      return Promise.all(
        data.categories.map(async ({ id, name }) => {
          const list = await get<SectorList>('/api/sectors', { categoryId: id }, signal)
          return { name, sectors: list.data.sectors }
        }),
      )
    },
    staleTime: Infinity,
  })

export const tradingDatesQuery = () => query<TradingDates>('/api/trading-dates')

export const sectorQuery = (id: number, params: { market?: MarketFilter; date?: string }) =>
  query<SectorDetail>(`/api/sectors/${id}`, params)

export const sectorSeriesQuery = (
  id: number,
  params: { market?: MarketFilter; benchmark?: Market; from?: string; to?: string },
) => query<SectorSeries>(`/api/sectors/${id}/series`, params)
