import type { Market } from '../../shared/api/types.ts'

export const marketName = (market: Market) => (market === 'KOSPI' ? '코스피' : '코스닥')
