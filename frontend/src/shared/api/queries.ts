import { queryOptions } from '@tanstack/react-query'
import { get, type Params } from './client.ts'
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
  sort?: 'rs' | 'changeRate' | 'tradingValue' | 'volume' | 'volumeRatio' | 'marketCap' | 'market'
  page?: number
  date?: string
}) => query<StockList>('/api/stocks', params)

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

export const tradingDatesQuery = () => query<TradingDates>('/api/trading-dates')

export const sectorQuery = (id: number, params: { market?: MarketFilter; date?: string }) =>
  query<SectorDetail>(`/api/sectors/${id}`, params)

export const sectorSeriesQuery = (
  id: number,
  params: { market?: MarketFilter; benchmark?: Market; from?: string; to?: string },
) => query<SectorSeries>(`/api/sectors/${id}/series`, params)
