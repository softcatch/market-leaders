import { expect, test } from 'vitest'
import { mockResponse } from './mock.ts'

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

const items = (path: string, name: string) => {
  const list = ok(path).data[name] as Item[]
  expect(list.length).toBeGreaterThan(0)
  return list
}

const tradingDates = () => ok('/api/trading-dates').data.dates as string[]
const stockPath = () => `/api/stocks/${String(items('/api/stocks', 'stocks')[0].code)}`
const sectorPath = () => `/api/sectors/${String(items('/api/sectors', 'sectors')[0].id)}`

// docs/04의 필드 표. 뒤에 ?가 붙은 필드는 null일 수 있지만 키는 있어야 한다
const STOCK = 'code name market sector? closePrice changeRate rs? volumeRatio?'
const SECTOR = 'id name stockCount kospiCount changeRate? rs? rank? rankChange? newHighCount'

const expectFields = (item: Item, fields: string) => {
  for (const field of fields.split(' ')) {
    const name = field.replace('?', '')
    expect(item).toHaveProperty(name)
    expect(item[name], name).not.toBeUndefined()
    if (!field.endsWith('?')) expect(item[name], name).not.toBeNull()
  }
}

test.each<[string, () => Item[], string]>([
  [
    '/api/leaders?tab=breakout',
    () => items('/api/leaders?tab=breakout', 'stocks'),
    `${STOCK.replace('rs?', 'rs')} highGapPct low52w`,
  ],
  [
    '/api/leaders?tab=near',
    () => items('/api/leaders?tab=near&maxGap=5', 'stocks'),
    `${STOCK.replace('rs?', 'rs')} highGapPct low52w`,
  ],
  ['/api/leaders counts', () => [ok('/api/leaders').data.counts as Item], 'breakout near'],
  ['/api/stocks 전체 수', () => [ok('/api/stocks').data], 'totalCount totalPages stocks'],
  [
    '/api/stocks 종목',
    () => items('/api/stocks', 'stocks'),
    `${STOCK} volume tradingValue marketCap isNewHigh?`,
  ],
  [
    '/api/stocks/{code}',
    () => [ok(stockPath()).data],
    `${STOCK} priceChange lowPrice? highPrice? low52w? high52w? tradingValue marketCap`,
  ],
  [
    '/api/stocks/{code}/candles',
    () => items(`${stockPath()}/candles?interval=day`, 'candles'),
    'date openPrice? highPrice? lowPrice? closePrice volume highDate? lowDate?',
  ],
  ['/api/sectors', () => items('/api/sectors', 'sectors'), `${SECTOR} topStock`],
  [
    '/api/sectors 대표 종목',
    () => items('/api/sectors', 'sectors').map((sector) => sector.topStock as Item),
    'code name market',
  ],
  ['/api/sector-categories', () => items('/api/sector-categories', 'categories'), 'id name'],
  [
    '/api/sectors/{id}',
    () => [ok(sectorPath()).data],
    `${SECTOR} categoryName rankedCount volumeRatio? aboveMa50Count`,
  ],
  [
    '/api/sectors/{id}/series',
    () => items(`${sectorPath()}/series?benchmark=KOSPI`, 'points'),
    'date indexValue? benchmarkValue',
  ],
])('%s 가짜 응답에 문서의 필드가 모두 있다', (_, load, fields) => {
  for (const item of load()) expectFields(item, fields)
})

test('종목의 산업군은 id와 name을 가지거나 null이다', () => {
  const sectors = items('/api/stocks', 'stocks').map((stock) => stock.sector as Item | null)
  for (const sector of sectors) if (sector !== null) expectFields(sector, 'id name')
})

test('trading-dates는 오래된 순서이고 중복이 없다', () => {
  const dates = tradingDates()
  expect(dates.length).toBeGreaterThan(1)
  expect(dates).toEqual([...new Set(dates)].sort())
})

const addDays = (date: string, days: number) =>
  new Date(Date.parse(date) + days * 86_400_000).toISOString().slice(0, 10)

test.each<[string, () => string]>([
  ['/api/leaders', () => '/api/leaders'],
  ['/api/stocks', () => '/api/stocks'],
  ['/api/sectors', () => '/api/sectors'],
  ['/api/sectors/{id}', sectorPath],
])('%s의 date: 휴장일은 앞 거래일로, 범위 밖과 형식 오류는 400으로 답한다', (_, path) => {
  const dates = tradingDates()
  const first = dates[0]
  const last = dates[dates.length - 1]
  const beforeHoliday = dates.find((date, i) => i < dates.length - 1 && addDays(date, 1) < dates[i + 1])
  if (beforeHoliday === undefined) throw new Error('가짜 거래일 사이에 휴장일이 있어야 한다')

  expect(ok(path()).asOf).toBe(last)
  expect(ok(`${path()}?date=${first}`).asOf).toBe(first)
  expect(ok(`${path()}?date=${addDays(beforeHoliday, 1)}`).asOf).toBe(beforeHoliday)

  for (const date of [addDays(first, -1), addDays(last, 1), '2025-02-30', '20250314', 'abc']) {
    const { status, body } = request(`${path()}?date=${date}`)
    expect(status, date).toBe(400)
    expect(body).toMatchObject({
      success: false,
      error: { code: expect.any(String), message: expect.any(String) },
    })
  }
})

test('없는 종목코드는 404와 STOCK-001로 답한다', () => {
  const { status, body } = request('/api/stocks/NOPE00')
  expect(status).toBe(404)
  expect(body).toMatchObject({ success: false, error: { code: 'STOCK-001' } })
})
