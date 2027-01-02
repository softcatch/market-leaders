import { expect, test } from 'vitest'
import type { StockListItem } from './api/types.ts'
import { sortStocks } from './sortStocks.ts'

// 모두 지어낸 값이다
const stock = (code: string, rs: number | null, marketCap = 100): StockListItem => ({
  code, name: '달빛중공업', market: 'KOSPI', sector: { id: 1, name: '조선' }, closePrice: 1000, changeRate: 1,
  rs, isDelisted: false, volumeRatio: 1, volume: 100, tradingValue: 100, marketCap, isNewHigh: false, highGapPct: 5,
})

test('RS가 없는 종목은 어느 방향이든 맨 뒤다', () => {
  const stocks = [stock('NONE', null), stock('HIGH', 10), stock('LOW', 9)]
  const codes = (dir: 'asc' | 'desc') => sortStocks(stocks, { key: 'rs', dir }).map(({ code }) => code)
  expect(codes('asc')).toEqual(['LOW', 'HIGH', 'NONE'])
  expect(codes('desc')).toEqual(['HIGH', 'LOW', 'NONE'])
})

test('값이 같으면 RS가 높은 순, 시가총액이 큰 순, 종목코드 순이다', () => {
  const stocks = [stock('E', null, 900), stock('D', 1, 900), stock('C', 80, 200), stock('B', 80, 1000), stock('A', 80, 200)]
  expect(sortStocks(stocks, { key: 'changeRate', dir: 'asc' }).map(({ code }) => code)).toEqual(['B', 'A', 'C', 'D', 'E'])
})
