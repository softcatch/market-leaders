import { expect, test } from 'vitest'
import type { StockListItem, StockSort } from './api/types.ts'
import { sortStocks } from './sortStocks.ts'

// 모두 지어낸 값이다
const stock = (code: string, values: Partial<StockListItem> = {}): StockListItem => ({
  code, name: '달빛중공업', market: 'KOSPI', sector: { id: 1, name: '조선' }, closePrice: 1000, changeRate: 1,
  rs: 50, isDelisted: false, volumeRatio: 1, volume: 100, tradingValue: 100, marketCap: 100, isNewHigh: false,
  ...values,
})
const codes = (stocks: StockListItem[], key: StockSort, dir: 'asc' | 'desc') =>
  sortStocks(stocks, { key, dir }).map(({ code }) => code)

test.each<[StockSort, Partial<StockListItem>, Partial<StockListItem>, Partial<StockListItem>]>([
  ['rs', { rs: null }, { rs: 9 }, { rs: 10 }],
  ['volumeRatio', { volumeRatio: null }, { volumeRatio: 0 }, { volumeRatio: 1.5 }],
  // 번호가 아니라 이름 순서다
  ['sector', { sector: null }, { sector: { id: 9, name: '반도체' } }, { sector: { id: 2, name: '조선' } }],
])('%s가 없는 종목은 어느 방향이든 맨 뒤이고, 받은 배열은 그대로다', (key, none, low, high) => {
  const stocks = [stock('NONE', none), stock('HIGH', high), stock('LOW', low)]
  const received = [...stocks]
  expect(codes(stocks, key, 'asc')).toEqual(['LOW', 'HIGH', 'NONE'])
  expect(codes(stocks, key, 'desc')).toEqual(['HIGH', 'LOW', 'NONE'])
  expect(stocks).toEqual(received)
})

test.each(['asc', 'desc'] as const)('값이 같으면 %s에서도 RS가 높은 순, 시가총액이 큰 순이다', (dir) => {
  const stocks = [
    stock('NO_RS', { rs: null, marketCap: 900 }),
    stock('LOW_RS', { rs: 1, marketCap: 900 }),
    stock('SMALL', { rs: 80, marketCap: 200 }),
    stock('BIG', { rs: 80, marketCap: 1000 }),
  ]
  expect(codes(stocks, 'changeRate', dir)).toEqual(['BIG', 'SMALL', 'LOW_RS', 'NO_RS'])
})

test('이름은 한국어 순서로 정렬한다', () => {
  // 한국어 순서는 한글이 영문보다 먼저다
  const stocks = [stock('EN', { name: 'ABC전자' }), stock('DA', { name: '달빛중공업' }), stock('GA', { name: '가온상사' })]
  expect(codes(stocks, 'name', 'asc')).toEqual(['GA', 'DA', 'EN'])
  expect(codes(stocks, 'name', 'desc')).toEqual(['EN', 'DA', 'GA'])
})
