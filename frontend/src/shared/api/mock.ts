// 개발 서버(vite.config.ts)에서만 쓰는 가짜 응답이다. 앱 코드에서 import하지 않는다.
// 종목, 산업군, 값은 모두 지어냈다. date를 바꾸면 asOf와 상장폐지 종목, 그 종목이 대표인 산업군의 topStock이 달라지고 지표는 그대로다.
import type {
  Candle,
  Candles,
  Leaders,
  SectorBase,
  SectorCategories,
  SectorDetail,
  SectorList,
  SectorListItem,
  SectorSeries,
  StockBase,
  StockDetail,
  StockList,
  StockListItem,
  StockSort,
  TradingDates,
} from './types.ts'

// listedOn이 없으면 가짜 거래일 첫날보다 먼저 상장했다
type Stock = StockListItem & StockDetail & { highGapPct: number; listedOn?: string }
type Sector = SectorListItem & Omit<SectorDetail, 'rankedCount' | 'categoryName'> & { categoryId: number }

const DAY = 86_400_000
const HOLIDAYS = ['2025-03-03', '2025-05-05', '2025-10-06', '2025-10-07', '2025-10-08', '2026-10-09']

const dates: string[] = []
for (let time = Date.parse('2025-02-24'); time <= Date.parse('2026-12-24'); time += DAY) {
  const day = new Date(time)
  const date = day.toISOString().slice(0, 10)
  if (day.getUTCDay() % 6 !== 0 && !HOLIDAYS.includes(date)) dates.push(date)
}
const lastDate = dates[dates.length - 1]

const categories = [
  { id: 1, name: '산업재' },
  { id: 2, name: '정보기술' },
]

const stocks: Stock[] = [
  {
    code: 'T00001', name: '달빛중공업', market: 'KOSPI', sector: { id: 1, name: '조선' },
    closePrice: 52300, changeRate: 4.6, priceChange: 2300, rs: 97, isDelisted: false, volumeRatio: 2.3,
    lowPrice: 49900, highPrice: 52800, low52w: 28450, high52w: 52800, highGapPct: 0.38,
    volume: 1840000, tradingValue: 94760000000, marketCap: 2092000000000, isNewHigh: true,
  },
  {
    code: 'T00021', name: '은하수반도체', market: 'KOSDAQ', sector: { id: 3, name: '반도체' },
    closePrice: 31200, changeRate: 2.3, priceChange: 700, rs: 91, isDelisted: false, volumeRatio: 1.75,
    lowPrice: 30300, highPrice: 31900, low52w: 15800, high52w: 31900, highGapPct: 0.95,
    volume: 620000, tradingValue: 19280000000, marketCap: 468000000000, isNewHigh: true,
  },
  {
    code: 'T00013', name: '서강디펜스', market: 'KOSPI', sector: { id: 2, name: '방산' },
    closePrice: 77400, changeRate: 1.57, priceChange: 1200, rs: 88, isDelisted: false, volumeRatio: 1.4,
    lowPrice: 75900, highPrice: 77800, low52w: 41000, high52w: 80000, highGapPct: 3.25,
    volume: 410000, tradingValue: 31570000000, marketCap: 1548000000000, isNewHigh: false,
  },
  {
    code: 'T00360', name: '여울워터', market: 'KOSDAQ', sector: { id: 27, name: '수처리' },
    closePrice: 4730, changeRate: -0.42, priceChange: -20, rs: 41, isDelisted: false, volumeRatio: 0.65,
    lowPrice: 4690, highPrice: 4780, low52w: 3900, high52w: 6200, highGapPct: 23.71,
    volume: 58000, tradingValue: 274000000, marketCap: 61500000000, isNewHigh: false,
  },
  // 거래정지일: 저가, 고가가 없고 평균 대비 거래량은 0이다
  {
    code: 'T00415', name: '고요상사', market: 'KOSPI', sector: null,
    closePrice: 12000, changeRate: 0, priceChange: 0, rs: 23, isDelisted: false, volumeRatio: 0,
    lowPrice: null, highPrice: null, low52w: 11200, high52w: 19800, highGapPct: 39.39,
    volume: 0, tradingValue: 0, marketCap: 144000000000, isNewHigh: false,
  },
  // 상장한 지 253거래일이 안 됐다
  {
    code: 'T00200', name: '새벽바이오', market: 'KOSDAQ', sector: null,
    closePrice: 8150, changeRate: -1.21, priceChange: -100, rs: null, isDelisted: false, volumeRatio: 0.8,
    lowPrice: 8090, highPrice: 8300, low52w: 7020, high52w: 13400, highGapPct: 39.18,
    volume: 96000, tradingValue: 785280000, marketCap: 97800000000, isNewHigh: null,
    listedOn: '2026-03-03',
  },
  // 앞선 거래일이 20일보다 적어 평균 대비 거래량도 없다. 달빛중공업보다 시가총액이 커서 '달빛' 검색 순서를 확인할 수 있다
  {
    code: 'T00500', name: '새달빛에너지', market: 'KOSPI', sector: null,
    closePrice: 40000, changeRate: 0.76, priceChange: 300, rs: null, isDelisted: false, volumeRatio: null,
    lowPrice: 39204, highPrice: 40400, low52w: 35884, high52w: 40498, highGapPct: 1.23,
    volume: 190000, tradingValue: 7600000000, marketCap: 3200000000000, isNewHigh: null,
    listedOn: '2026-12-07',
  },
  // 지금은 상장폐지됐다. 지난 날짜에만 나오고, 그때 수처리의 대표 종목이다
  {
    code: 'T00377', name: '옛샘정수', market: 'KOSDAQ', sector: { id: 27, name: '수처리' },
    closePrice: 2140, changeRate: -3.17, priceChange: -70, rs: 82, isDelisted: true, volumeRatio: 1.1,
    lowPrice: 2110, highPrice: 2230, low52w: 1650, high52w: 2240, highGapPct: 4.46,
    volume: 132000, tradingValue: 284000000, marketCap: 25700000000, isNewHigh: false,
  },
]

const sectors: Sector[] = [
  {
    id: 1, name: '조선', categoryId: 1, stockCount: 12, kospiCount: 8, changeRate: 2.35,
    rs: 99, rank: 1, rankChange: 0, newHighCount: 4, volumeRatio: 1.6, aboveMa50Count: 9,
    topStock: { code: 'T00001', name: '달빛중공업', market: 'KOSPI', isDelisted: false },
  },
  {
    id: 2, name: '방산', categoryId: 1, stockCount: 9, kospiCount: 6, changeRate: 1.12,
    rs: 74, rank: 2, rankChange: 3, newHighCount: 1, volumeRatio: 1.25, aboveMa50Count: 6,
    topStock: { code: 'T00013', name: '서강디펜스', market: 'KOSPI', isDelisted: false },
  },
  {
    id: 3, name: '반도체', categoryId: 2, stockCount: 20, kospiCount: 5, changeRate: -0.85,
    rs: 50, rank: 3, rankChange: -1, newHighCount: 2, volumeRatio: 0.95, aboveMa50Count: 8,
    topStock: { code: 'T00021', name: '은하수반도체', market: 'KOSDAQ', isDelisted: false },
  },
  // 3종목 미만이라 순위가 없다
  {
    id: 27, name: '수처리', categoryId: 1, stockCount: 2, kospiCount: 0, changeRate: -0.42,
    rs: null, rank: null, rankChange: null, newHighCount: 0, volumeRatio: 0.65, aboveMa50Count: 0,
    topStock: { code: 'T00360', name: '여울워터', market: 'KOSDAQ', isDelisted: false },
  },
]

const ok = <T>(data: T, asOf = lastDate) => ({ status: 200, body: { success: true, asOf, data } })
const fail = (status: number, code: string, message: string) => ({
  status,
  body: { success: false, error: { code, message } },
})

export function mockResponse(url: URL, data = stocks): { status: number; body: unknown } {
  const [, , resource, rawId, child] = url.pathname.split('/')
  const id = rawId && decodeURIComponent(rawId)
  const params = url.searchParams

  if (resource === 'trading-dates') return ok<TradingDates>({ dates })
  if (resource === 'sector-categories') return ok<SectorCategories>({ categories })

  if (resource === 'stocks' && id) {
    const stock = stocks.find(({ code, isDelisted }) => code === id && !isDelisted)
    if (!stock) return fail(404, 'STOCK-001', '볼 수 없는 종목입니다.')
    return child === 'candles' ? ok(candles(stock, params)) : ok(stockDetail(stock))
  }

  const sector = resource === 'sectors' && id ? sectors.find((s) => String(s.id) === id) : undefined
  if (resource === 'sectors' && id && !sector) return fail(404, 'SECTOR-001', '볼 수 없는 산업군입니다.')
  if (sector && child === 'series') return ok(series(params))

  const asOf = resolveDate(params.get('date'))
  // MOCK- 코드는 문서에 없는 임시 값이다. 화면이 이 값에 기대면 안 된다
  if (!asOf) return fail(400, 'MOCK-400', '고를 수 없는 날짜입니다.')

  if (resource === 'leaders') return ok(leaders(params, stocks.filter(shownOn(asOf))), asOf)
  if (resource === 'stocks') return ok(stockList(params, data.filter(shownOn(asOf))), asOf)
  if (sector) return ok(sectorDetail(sector), asOf)
  if (resource === 'sectors') return ok(sectorList(params, asOf), asOf)
  return fail(404, 'MOCK-404', '없는 주소입니다.')
}

function resolveDate(date: string | null) {
  if (date === null) return lastDate
  const time = /^\d{4}-\d{2}-\d{2}$/.test(date) ? Date.parse(date) : NaN
  // 2025-02-30처럼 없는 날짜는 다른 날로 넘어가므로 되돌려 비교한다
  if (Number.isNaN(time) || new Date(time).toISOString().slice(0, 10) !== date) return undefined
  if (date > lastDate) return undefined
  return dates.findLast((tradingDate) => tradingDate <= date)
}

// 상장폐지 종목은 최근 날짜에서 뺀다
const shownOn = (asOf: string) => (stock: Stock) => !stock.isDelisted || asOf < lastDate

const inMarket = (params: URLSearchParams) => {
  const market = params.get('market') || 'ALL'
  return (stock: Stock) => market === 'ALL' || stock.market === market
}

const stockBase = (s: Stock): StockBase => ({
  code: s.code,
  name: s.name,
  market: s.market,
  sector: s.sector,
  closePrice: s.closePrice,
  changeRate: s.changeRate,
  rs: s.rs,
  isDelisted: s.isDelisted,
  volumeRatio: s.volumeRatio,
})

function leaders(params: URLSearchParams, data: Stock[]): Leaders {
  const maxGap = Number(params.get('maxGap') || 5)
  const pick = (tab: string) =>
    data
      .filter(inMarket(params))
      .filter((s) => (tab === 'near' ? !s.isNewHigh && s.highGapPct <= maxGap : s.isNewHigh))
      .flatMap((s) =>
        s.rs !== null && s.rs >= 80 && s.low52w !== null
          ? [{ ...stockBase(s), rs: s.rs, highGapPct: s.highGapPct, low52w: s.low52w }]
          : [],
      )
  return {
    counts: { breakout: pick('breakout').length, near: pick('near').length },
    stocks: pick(params.get('tab') || 'breakout'),
  }
}

const sortValue = (s: Stock, sort: StockSort) => (sort === 'sector' ? (s.sector?.name ?? null) : s[sort])

// 값이 없으면 방향과 관계없이 맨 뒤
function compare(a: string | number | null, b: string | number | null, dir: string) {
  if (a === b) return 0
  if (a === null) return 1
  if (b === null) return -1
  const order = typeof a === 'string' ? a.localeCompare(String(b), 'ko') : a - Number(b)
  return dir === 'asc' ? order : -order
}

const CHO = 'ㄱㄲㄴㄷㄸㄹㅁㅂㅃㅅㅆㅇㅈㅉㅊㅋㅌㅍㅎ'
const JONG = ' ㄱㄲㄳㄴㄵㄶㄷㄹㄺㄻㄼㄽㄾㄿㅀㅁㅂㅄㅅㅆㅇㅈㅊㅋㅌㅍㅎ'
const PAIR: Record<string, string> = {
  ㄳ: 'ㄱㅅ', ㄵ: 'ㄴㅈ', ㄶ: 'ㄴㅎ', ㄺ: 'ㄹㄱ', ㄻ: 'ㄹㅁ', ㄼ: 'ㄹㅂ', ㄽ: 'ㄹㅅ', ㄾ: 'ㄹㅌ', ㄿ: 'ㄹㅍ', ㅀ: 'ㄹㅎ', ㅄ: 'ㅂㅅ',
}
const syllable = (index: number) => String.fromCharCode(0xac00 + index)
const syllableIndex = (char: string) => (/^[가-힣]$/.test(char) ? char.charCodeAt(0) - 0xac00 : -1)
const normalize = (value: string) => value.toLowerCase().replace(/\s/g, '')

// 초성은 그 초성의 모든 글자와, 받침 없는 마지막 글자는 받침이 있는 글자와도 맞는다
const searchPattern = (query: string) =>
  [...query]
    .flatMap((char) => [...(PAIR[char] ?? char)])
    .map((char, i, chars) => {
      const cho = CHO.indexOf(char)
      if (cho >= 0) return `[${char}${syllable(cho * 588)}-${syllable(cho * 588 + 587)}]`
      const index = syllableIndex(char)
      if (i === chars.length - 1 && index >= 0 && index % 28 === 0) return `[${char}-${syllable(index + 27)}]`
      return char.replace(/[.*+?^${}()|[\]\\]/g, '\\$&')
    })
    .join('')

// 마지막 글자의 받침을 다음 글자의 첫소리로 넘긴다(깅 → 기ㅇ, 값 → 갑ㅅ). 넘길 받침이 없으면 그대로 준다
function moveFinal(query: string) {
  const index = syllableIndex(query.slice(-1))
  if (index < 0 || index % 28 === 0) return query
  const final = JONG[index % 28]
  const [stay, next] = PAIR[final] ?? ` ${final}`
  return query.slice(0, -1) + syllable(index - (index % 28) + JONG.indexOf(stay)) + next
}

function stockList(params: URLSearchParams, data: Stock[]): StockList {
  const query = normalize(params.get('query') ?? '')
  const exact = searchPattern(query)
  const moved = searchPattern(moveFinal(query))
  const sectorId = params.get('sectorId')
  const minRs = params.get('minRs')
  const codes = params.get('codes')?.split(',')
  const sort = (params.get('sort') || 'rs') as StockSort
  const dir = params.get('dir') || (['name', 'sector', 'market'].includes(sort) ? 'asc' : 'desc')
  const bySearch = query !== '' && !params.get('sort')
  const matches = (pattern: string, s: Stock) => new RegExp(pattern).test(normalize(s.name))
  // 이름이 검색어로 시작하면 먼저, 그중 받침까지 그대로 맞으면 더 먼저
  const prefixRank = (s: Stock) => (matches(`^${exact}`, s) ? 2 : matches(`^${moved}`, s) ? 1 : 0)
  const page = Number(params.get('page') || 1)

  const found = data
    .filter(inMarket(params))
    .filter((s) => matches(`${exact}|${moved}`, s) || normalize(s.code).includes(query))
    .filter((s) => !sectorId || String(s.sector?.id) === sectorId)
    .filter((s) => !minRs || (s.rs !== null && s.rs >= Number(minRs)))
    .filter((s) => params.get('newHigh') !== 'true' || s.isNewHigh)
    .filter((s) => !codes || codes.includes(s.code))
    .sort(
      (a, b) =>
        (bySearch
          ? prefixRank(b) - prefixRank(a) || b.marketCap - a.marketCap
          : compare(sortValue(a, sort), sortValue(b, sort), dir)) ||
        compare(a.rs, b.rs, 'desc') ||
        b.marketCap - a.marketCap ||
        compare(a.code, b.code, 'asc'),
    )
  // 관심 종목과 산업군 상세는 페이지를 나누지 않는다
  const all = codes || sectorId

  return {
    totalCount: found.length,
    totalPages: all ? Math.min(found.length, 1) : Math.ceil(found.length / 50),
    stocks: (all ? found : found.slice((page - 1) * 50, page * 50)).map((s) => ({
      ...stockBase(s),
      volume: s.volume,
      tradingValue: s.tradingValue,
      marketCap: s.marketCap,
      isNewHigh: s.isNewHigh,
      highGapPct: s.highGapPct,
    })),
  }
}

const stockDetail = (s: Stock): StockDetail => ({
  ...stockBase(s),
  priceChange: s.priceChange,
  lowPrice: s.lowPrice,
  highPrice: s.highPrice,
  low52w: s.low52w,
  high52w: s.high52w,
  tradingValue: s.tradingValue,
  marketCap: s.marketCap,
})

// 기준일 값에서 거꾸로 만든 물결 모양 값
const wave = (last: number, i: number) => last * (1 - 0.15 * Math.sin((dates.length - 1 - i) / 20))

function candles(stock: Stock, params: URLSearchParams): Candles {
  const to = params.get('to') || lastDate
  const from = params.get('from')
  const keyLength = { month: 7, year: 4 }[params.get('interval') ?? '']
  const keyOf = (date: string) => {
    if (params.get('interval') !== 'week') return date.slice(0, keyLength)
    const time = Date.parse(date)
    return String(time - ((new Date(time).getUTCDay() + 6) % 7) * DAY) // 그 주 월요일
  }

  const bars = new Map<string, Candle>()
  dates.forEach((date, i) => {
    if (date > to || (stock.listedOn && date < stock.listedOn)) return
    const bar = bars.get(keyOf(date))
    bars.set(keyOf(date), bar ? merge(bar, dayCandle(stock, date, i)) : dayCandle(stock, date, i))
  })
  const all = [...bars.values()]
  if (!from) return { candles: all }
  const start = all.findIndex(({ date }) => date >= from)
  if (start < 0) return { candles: [] }
  return { candles: all.slice(Math.max(0, start - Number(params.get('warmup') || 120))) }
}

function dayCandle(stock: Stock, date: string, i: number): Candle {
  // 거래정지 봉: 기준일에 멈춘 종목의 마지막 날과, 모든 종목의 뒤에서 30번째 날
  const halted = i === dates.length - 30 || (i === dates.length - 1 && stock.volume === 0)
  // 거래정지 봉은 직전 종가를 유지한다. 기준일에 멈춘 종목은 하루 당겨 직전 거래일부터 기준일 종가가 되게 한다
  const shift = stock.volume === 0 ? 1 : 0
  const closePrice = Math.round(wave(stock.closePrice, (halted ? i - 1 : i) + shift))
  if (halted) {
    return { date, openPrice: null, highPrice: null, lowPrice: null, closePrice, volume: 0, highDate: null, lowDate: null }
  }
  const openPrice = Math.round(closePrice * (i % 3 === 0 ? 1.01 : 0.99))
  return {
    date,
    openPrice,
    highPrice: Math.round(Math.max(openPrice, closePrice) * 1.01),
    lowPrice: Math.round(Math.min(openPrice, closePrice) * 0.99),
    closePrice,
    volume: 100000 + (i % 7) * 30000,
    highDate: date,
    lowDate: date,
  }
}

function merge(bar: Candle, day: Candle): Candle {
  const higher = (day.highPrice ?? -Infinity) > (bar.highPrice ?? -Infinity)
  const lower = (day.lowPrice ?? Infinity) < (bar.lowPrice ?? Infinity)
  return {
    date: bar.date,
    openPrice: bar.openPrice ?? day.openPrice,
    highPrice: higher ? day.highPrice : bar.highPrice,
    lowPrice: lower ? day.lowPrice : bar.lowPrice,
    closePrice: day.closePrice,
    volume: bar.volume + day.volume,
    highDate: higher ? day.highDate : bar.highDate,
    lowDate: lower ? day.lowDate : bar.lowDate,
  }
}

const sectorBase = (s: Sector): SectorBase => ({
  id: s.id,
  name: s.name,
  stockCount: s.stockCount,
  kospiCount: s.kospiCount,
  changeRate: s.changeRate,
  rs: s.rs,
  rank: s.rank,
  rankChange: s.rankChange,
  newHighCount: s.newHighCount,
})

// 산업군은 market과 change를 무시하고 늘 같은 값을 준다
function sectorList(params: URLSearchParams, asOf: string): SectorList {
  const delisted = stocks.filter(({ isDelisted }) => isDelisted).filter(shownOn(asOf))
  const topStock = (s: Sector) => {
    const top = delisted.find(({ sector }) => sector?.id === s.id)
    return top ? { code: top.code, name: top.name, market: top.market, isDelisted: true } : s.topStock
  }
  const categoryId = params.get('categoryId')
  return {
    sectors: sectors
      .filter((s) => !categoryId || String(s.categoryId) === categoryId)
      .map((s) => ({ ...sectorBase(s), topStock: topStock(s) })),
  }
}

const sectorDetail = (s: Sector): SectorDetail => ({
  ...sectorBase(s),
  categoryName: categories.find(({ id }) => id === s.categoryId)!.name,
  rankedCount: sectors.filter(({ rank }) => rank !== null).length,
  volumeRatio: s.volumeRatio,
  aboveMa50Count: s.aboveMa50Count,
})

function series(params: URLSearchParams): SectorSeries {
  const from = params.get('from') || dates[0]
  const to = params.get('to') || lastDate
  const benchmark = params.get('benchmark') === 'KOSDAQ' ? 912.4 : 3154.83
  const round = (value: number) => Math.round(value * 100) / 100
  return {
    points: dates
      .map((date, i) => ({
        date,
        indexValue: round(wave(246.97, i)),
        benchmarkValue: round(benchmark * (1 - (dates.length - 1 - i) / 2000)),
      }))
      .filter(({ date }) => date >= from && date <= to),
  }
}
