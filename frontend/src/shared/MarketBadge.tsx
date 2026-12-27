import type { Market } from './api/types.ts'

export function MarketBadge({ market }: { market: Market }) {
  return <span className={`badge ${market.toLowerCase()}`}>{market === 'KOSPI' ? '코스피' : '코스닥'}</span>
}
