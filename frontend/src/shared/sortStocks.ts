import type { StockListItem, StockSort } from './api/types.ts'

export type SortOf<K extends string> = { key: K; dir: 'asc' | 'desc' }
export type Sort = SortOf<StockSort>

export const isText = (key: string) => key === 'name' || key === 'sector'
// 처음 고를 때의 방향. 신고가까지는 가까운 종목이 먼저다
export const firstDir = (key: string) => (isText(key) || key === 'highGapPct' ? 'asc' : 'desc')
export const reverse = <K extends string>({ key, dir }: SortOf<K>): SortOf<K> => ({ key, dir: dir === 'asc' ? 'desc' : 'asc' })

// 서버가 받는 market은 화면에서 쓰지 않는다
export const STOCK_SORTS: readonly StockSort[] = [
  'name', 'sector', 'closePrice', 'changeRate', 'rs', 'highGapPct', 'volumeRatio', 'volume', 'tradingValue', 'marketCap',
]

const valueOf = (stock: StockListItem, key: StockSort) => (key === 'sector' ? (stock.sector?.name ?? null) : stock[key])

// 값이 없으면 방향과 관계없이 맨 뒤다
function compare(a: string | number | null, b: string | number | null, dir: Sort['dir']) {
  if (a === null || b === null) return Number(a === null) - Number(b === null)
  const order = typeof a === 'string' ? a.localeCompare(String(b), 'ko') : a - Number(b)
  return dir === 'asc' ? order : -order
}

// 동점 처리는 서버(docs/04-erd-and-api.md)와 같다
export const sortStocks = (stocks: StockListItem[], { key, dir }: Sort) =>
  stocks.toSorted(
    (a, b) =>
      compare(valueOf(a, key), valueOf(b, key), dir) ||
      compare(a.rs, b.rs, 'desc') ||
      b.marketCap - a.marketCap ||
      compare(a.code, b.code, 'asc'),
  )
