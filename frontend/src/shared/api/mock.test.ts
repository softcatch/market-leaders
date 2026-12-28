import { expect, test } from 'vitest'
import { mockResponse } from './mock.ts'
import type { StockDetail, StockList } from './types.ts'

type Body = { success: boolean; asOf: string; data: unknown }

const ok = (path: string) => {
  const response = mockResponse(new URL(path, 'http://localhost'))
  const body = response.body as Body
  expect(response.status).toBe(200)
  expect(body.success).toBe(true)
  expect(body.asOf).toMatch(/^\d{4}-\d{2}-\d{2}$/)
  return body
}

const stockList = (params: string) => ok(`/api/stocks?${params}`).data as StockList
const codesOf = (stocks: { code: string }[]) => stocks.map(({ code }) => code)

test('stocks는 codes나 sectorId가 있으면 50종목이 넘어도 한 번에 모두 준다', () => {
  // 가짜 종목이 50개보다 적어 두 번째 인자로 늘린 목록을 넣는다
  const [first] = stockList('').stocks
  const detail = ok(`/api/stocks/${first.code}`).data as StockDetail
  const many = Array.from({ length: 60 }, (_, i) => ({
    ...first,
    ...detail,
    highGapPct: 0,
    code: `M${i}`,
    sector: { id: 1, name: '조선' },
  }))
  const list = (params: string) => {
    const { body } = mockResponse(new URL(`/api/stocks?${params}`, 'http://localhost'), many)
    return (body as { data: StockList }).data
  }

  expect(list('').stocks).toHaveLength(50)
  for (const params of [`codes=${codesOf(many).join(',')}`, 'sectorId=1']) {
    const { stocks, ...counts } = list(params)
    expect(new Set(codesOf(stocks)), params).toEqual(new Set(codesOf(many)))
    expect(counts, params).toEqual({ totalCount: 60, totalPages: 1 })
  }
})
