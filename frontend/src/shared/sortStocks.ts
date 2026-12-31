import type { StockListItem, StockSort } from './api/types.ts'

export type Sort = { key: StockSort; dir: 'asc' | 'desc' }

export const STOCK_SORTS: readonly StockSort[] = [
  'name', 'sector', 'market', 'closePrice', 'changeRate', 'rs', 'volumeRatio', 'volume', 'tradingValue', 'marketCap',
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
