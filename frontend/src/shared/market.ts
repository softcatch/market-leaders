import type { MarketFilter } from './api/types.ts'
import { save, useSaved } from './storage.ts'

const KEY = 'ml.market'

const toMarket = (saved: unknown): MarketFilter => (saved === 'KOSPI' || saved === 'KOSDAQ' ? saved : 'ALL')
const setMarket = (market: MarketFilter) => save(KEY, market)

export const useMarket = () => [useSaved(KEY, toMarket), setMarket] as const
