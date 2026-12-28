import { expect, test } from 'vitest'
import { mockResponse } from './mock.ts'
import type { stocksQuery } from './queries.ts'
import type { Leaders, SectorList, StockDetail, StockList, StockListItem } from './types.ts'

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
const STOCK = 'code name market sector? closePrice changeRate rs? isDelisted volumeRatio?'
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
    'code name market isDelisted',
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

test.each(['', '/candles'])('없는 종목코드는 상세와 차트에서 404와 STOCK-001로 답한다: %s', (child) => {
  const { status, body } = request(`/api/stocks/NOPE00${child}`)
  expect(status).toBe(404)
  expect(body).toMatchObject({ success: false, error: { code: 'STOCK-001', message: '볼 수 없는 종목입니다.' } })
})

const stockList = (params: string) => ok(`/api/stocks?${params}`).data as StockList
const codesOf = (stocks: { code: string }[]) => stocks.map(({ code }) => code)

type Sort = NonNullable<Parameters<typeof stocksQuery>[0]['sort']>
type Value = string | number | null

// 값이 없으면 방향과 관계없이 맨 뒤
const compare = (a: Value, b: Value, dir: 'asc' | 'desc') => {
  if (a === b) return 0
  if (a === null) return 1
  if (b === null) return -1
  const order = typeof a === 'string' ? a.localeCompare(String(b), 'ko') : a - Number(b)
  return dir === 'asc' ? order : -order
}

const byTieBreak = (a: StockListItem, b: StockListItem) =>
  compare(a.rs, b.rs, 'desc') || b.marketCap - a.marketCap || compare(a.code, b.code, 'asc')

test.each<[Sort, 'asc' | 'desc']>([
  ['name', 'asc'],
  ['sector', 'asc'],
  ['market', 'asc'],
  ['closePrice', 'desc'],
  ['rs', 'desc'],
  ['changeRate', 'desc'],
  ['tradingValue', 'desc'],
  ['volume', 'desc'],
  ['volumeRatio', 'desc'],
  ['marketCap', 'desc'],
])('stocks의 %s 정렬: 기본 방향은 %s이고 빈 값은 맨 뒤, 같은 값은 RS·시가총액·코드 순이다', (sort, defaultDir) => {
  const valueOf = (s: StockListItem) => (sort === 'sector' ? (s.sector?.name ?? null) : s[sort])

  for (const dir of ['asc', 'desc'] as const) {
    const { stocks } = stockList(`sort=${sort}&dir=${dir}`)
    expect(new Set(stocks.map(valueOf)).size).toBeGreaterThan(1)
    const expected = stocks.toSorted(
      (a, b) => compare(valueOf(a), valueOf(b), dir) || byTieBreak(a, b),
    )
    expect(codesOf(stocks), dir).toEqual(codesOf(expected))
  }
  expect(stockList(`sort=${sort}`)).toEqual(stockList(`sort=${sort}&dir=${defaultDir}`))
})

test('stocks는 codes나 sectorId가 있으면 page를 무시하고 모두 주고, 없는 종목은 뺀다', () => {
  const { stocks } = stockList('')
  const sectorId = stocks.find(({ sector }) => sector !== null)?.sector?.id
  const inSector = stocks.filter(({ sector }) => sector?.id === sectorId)

  for (const [params, expected] of [
    [`codes=${[...codesOf(stocks), 'NOPE00'].join(',')}`, stocks],
    [`sectorId=${sectorId}`, inSector],
  ] as const) {
    const all = stockList(`${params}&page=2`)
    expect(codesOf(all.stocks), params).toEqual(codesOf(expected))
    expect(all, params).toMatchObject({ totalCount: expected.length, totalPages: 1 })
  }
  for (const params of ['codes=NOPE00', 'sectorId=999999']) {
    expect(stockList(params), params).toEqual({ totalCount: 0, totalPages: 0, stocks: [] })
  }
})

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

test('stocks는 query만 있으면 이름이 검색어로 시작하는 종목 먼저, 그다음 시가총액 순이다', () => {
  const { stocks } = stockList('')
  // 시가총액 순서만으로는 맞을 수 없는 검색어: 이름 중간에 든 종목이 시가총액은 더 크다
  const query = stocks
    .flatMap(({ name }) => [...name].map((_, i) => name.slice(0, i + 1)))
    .find((word) =>
      stocks.some(
        (a) =>
          a.name.startsWith(word) &&
          stocks.some((b) => b.name.indexOf(word) > 0 && b.marketCap > a.marketCap),
      ),
    )

  // 이름이 아니라 코드로 찾는 T0은 시가총액 순서만 확인한다
  for (const word of ['T0', query ?? '']) {
    const found = stockList(`query=${encodeURIComponent(word)}`).stocks
    const starts = (s: StockListItem) => Number(s.name.startsWith(word))
    const expected = found.toSorted((a, b) => starts(b) - starts(a) || b.marketCap - a.marketCap)
    expect(found.length).toBeGreaterThan(1)
    expect(codesOf(found), word).toEqual(codesOf(expected))
  }
  expect(query, '이름 앞과 중간에 같은 글자가 든 가짜 종목이 있어야 한다').toBeDefined()
})

test('leaders의 breakout 탭에서도 maxGap으로 counts.near를 센다', () => {
  const leaders = (tab: string, maxGap: number) =>
    ok(`/api/leaders?tab=${tab}&maxGap=${maxGap}`).data as Leaders
  const [narrow, wide] = [leaders('breakout', 0), leaders('breakout', 100)]

  expect(narrow.counts.near).toBeLessThan(wide.counts.near)
  expect(wide.counts.near).toBe(leaders('near', 100).stocks.length)
  expect(narrow.stocks).toEqual(wide.stocks)
})

const sectorList = (params: string) => ok(`/api/sectors?${params}`).data as SectorList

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

test('주도주 보드도 최근 날짜에서만 상장폐지 종목을 빼고 개수에 세지 않는다', () => {
  const { date } = findDelisted()
  const leaders = (params: string) => ok(`/api/leaders?maxGap=100&${params}`).data as Leaders

  for (const day of [date, tradingDates().at(-1)]) {
    const breakout = leaders(`tab=breakout&date=${day}`)
    const near = leaders(`tab=near&date=${day}`)
    // 같은 날 종목 목록의 RS 80 이상과 같은 종목이어야 한다
    const expected = codesOf(stockList(`minRs=80&date=${day}`).stocks)
    expect(new Set(codesOf([...breakout.stocks, ...near.stocks])), day).toEqual(new Set(expected))
    expect(breakout.counts, day).toEqual({ breakout: breakout.stocks.length, near: near.stocks.length })
  }
  for (const tab of ['breakout', 'near']) {
    expect(leaders(`tab=${tab}`).stocks.filter(({ isDelisted }) => isDelisted), tab).toEqual([])
  }
})

test('대표 종목이 상장폐지된 산업군은 지난 날짜에 하나 있고 최근 날짜에는 없다', () => {
  const delistedTops = (date: string) =>
    sectorList(`date=${date}`)
      .sectors.map(({ topStock }) => topStock)
      .filter(({ isDelisted }) => isDelisted)
  const dates = tradingDates()

  const past = dates.slice(0, -1).findLast((date) => delistedTops(date).length > 0)
  if (past === undefined) throw new Error('지난 날짜에 topStock.isDelisted가 true인 산업군이 있어야 한다')
  const tops = delistedTops(past)
  expect(tops).toHaveLength(1)
  expectUnavailable(tops[0].code)

  expect(delistedTops(dates[dates.length - 1])).toEqual([])
  for (const { topStock } of [...sectorList('').sectors, ...sectorList(`date=${past}`).sectors]) {
    expect(typeof topStock.isDelisted, topStock.code).toBe('boolean')
  }
})
