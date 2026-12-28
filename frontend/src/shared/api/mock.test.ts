import { expect, test } from 'vitest'
import { mockResponse } from './mock.ts'
import type { StockDetail, StockList } from './types.ts'

type Item = Record<string, unknown>
type Body = { success: boolean; asOf: string; data: Item; error: { code: string; message: string } }

const request = (path: string) => {
  const { status, body } = mockResponse(new URL(path, 'http://localhost'))
  return { status, body: body as Body }
}

const ok = (path: string) => {
  const { status, body } = request(path)
  expect(status).toBe(200)
  expect(body.success).toBe(true)
  expect(body.asOf).toMatch(/^\d{4}-\d{2}-\d{2}$/)
  return body
}

const tradingDates = () => ok('/api/trading-dates').data.dates as string[]
const addDays = (date: string, days: number) =>
  new Date(Date.parse(date) + days * 86_400_000).toISOString().slice(0, 10)

test('date가 휴장일이면 앞 거래일로, 범위 밖이거나 형식이 틀리면 400으로 답한다', () => {
  const path = '/api/leaders'
  const dates = tradingDates()
  const first = dates[0]
  const last = dates[dates.length - 1]
  const beforeHoliday = dates.find((date, i) => i < dates.length - 1 && addDays(date, 1) < dates[i + 1])
  if (beforeHoliday === undefined) throw new Error('가짜 거래일 사이에 휴장일이 있어야 한다')

  expect(ok(path).asOf).toBe(last)
  expect(ok(`${path}?date=${first}`).asOf).toBe(first)
  expect(ok(`${path}?date=${addDays(beforeHoliday, 1)}`).asOf).toBe(beforeHoliday)

  for (const date of [addDays(first, -1), addDays(last, 1), '2025-02-30', '20250314', 'abc']) {
    const { status, body } = request(`${path}?date=${date}`)
    expect(status, date).toBe(400)
    expect(body).toMatchObject({
      success: false,
      error: { code: expect.any(String), message: expect.any(String) },
    })
  }
})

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

const expectUnavailable = (code: string) => {
  for (const child of ['', '/candles']) {
    expect(request(`/api/stocks/${code}${child}`), child).toMatchObject({
      status: 404,
      body: { success: false, error: { code: 'STOCK-001', message: '볼 수 없는 종목입니다.' } },
    })
  }
}

// 가짜 상장폐지 종목이 나오는 지난 날짜와 그 종목
const findDelisted = () => {
  for (const date of tradingDates().slice(0, -1).reverse()) {
    const stock = stockList(`date=${date}`).stocks.find(({ isDelisted }) => isDelisted)
    if (stock) return { date, stock }
  }
  throw new Error('지난 날짜의 목록에 isDelisted가 true인 가짜 종목이 있어야 한다')
}

test('상장폐지 종목은 지난 날짜의 목록에만 나오고 상세와 차트는 STOCK-001로 답한다', () => {
  const { date, stock } = findDelisted()
  const { code, name, sector } = stock
  expect(codesOf(stockList(`date=${date}&codes=${code}`).stocks)).toEqual([code])

  const last = tradingDates().at(-1)
  const searches = ['', `query=${encodeURIComponent(name)}`, `query=${code}`, `codes=${code}`, `sectorId=${sector?.id}`]
  for (const params of searches) {
    // 최근 날짜는 date를 생략하거나 직접 적을 수 있다
    for (const latest of [params, `${params}&date=${last}`]) {
      const { totalCount, stocks } = stockList(latest)
      expect(codesOf(stocks), latest).not.toContain(code)
      expect(stocks.filter(({ isDelisted }) => isDelisted), latest).toEqual([])
      expect(totalCount, latest).toBe(stocks.length)
    }
  }
  expectUnavailable(code)
})
