// 응답 모양의 정본은 docs/04-erd-and-api.md다. 금액은 원, 비율은 %, 날짜는 YYYY-MM-DD다.
export type Market = 'KOSPI' | 'KOSDAQ'
export type MarketFilter = 'ALL' | Market

export type StockBase = {
  code: string
  name: string
  market: Market
  sector: { id: number; name: string } | null
  closePrice: number
  changeRate: number | null
  rs: number | null
  isDelisted: boolean
  volumeRatio: number | null
}

export type LeaderStock = StockBase & { rs: number; highGapPct: number; low52w: number | null }

export type Leaders = {
  counts: { breakout: number; near: number }
  stocks: LeaderStock[]
}

export type StockListItem = StockBase & {
  volume: number
  tradingValue: number
  marketCap: number
  isNewHigh: boolean | null
  highGapPct: number | null
}

export type StockList = { totalCount: number; totalPages: number; stocks: StockListItem[] }

export type StockSort =
  | 'name'
  | 'sector'
  | 'market'
  | 'closePrice'
  | 'changeRate'
  | 'rs'
  | 'highGapPct'
  | 'volumeRatio'
  | 'volume'
  | 'tradingValue'
  | 'marketCap'

export type StockDetail = StockBase & {
  priceChange: number
  lowPrice: number | null
  highPrice: number | null
  low52w: number | null
  high52w: number | null
  tradingValue: number
  marketCap: number
}

export type Candle = {
  date: string
  openPrice: number | null
  highPrice: number | null
  lowPrice: number | null
  closePrice: number
  volume: number
  highDate: string | null
  lowDate: string | null
}

export type Candles = { candles: Candle[] }

export type SectorBase = {
  id: number
  name: string
  stockCount: number
  kospiCount: number
  changeRate: number | null
  rs: number | null
  rank: number | null
  rankChange: number | null
  newHighCount: number
}

export type SectorListItem = SectorBase & {
  topStock: { code: string; name: string; market: Market; isDelisted: boolean }
}

export type SectorList = { sectors: SectorListItem[] }

export type SectorDetail = SectorBase & {
  categoryName: string
  rankedCount: number
  volumeRatio: number | null
  aboveMa50Count: number
}

export type SectorCategories = { categories: { id: number; name: string }[] }

export type SectorSeries = {
  points: { date: string; indexValue: number | null; benchmarkValue: number }[]
}

export type TradingDates = { dates: string[] }
