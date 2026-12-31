import { load, save, useSaved } from '../../shared/storage.ts'

type Unit = 'day' | 'week' | 'month'
export type Values = Record<string, string>

// period는 기간, count는 개수, average는 평균을 셀 때 쓰는 말. max는 기간과 골든크로스 유지 기간의 최댓값
export const UNITS: Record<Unit, { name: string; period: string; count: string; average: string; max: number }> = {
  day: { name: '일봉', period: '거래일', count: '일', average: '일', max: 250 },
  week: { name: '주봉', period: '개 주봉', count: '개 주봉', average: '주', max: 52 },
  month: { name: '월봉', period: '개 월봉', count: '개 월봉', average: '개월', max: 12 },
}
export const unitOf = (values: Values) => UNITS[values.interval as Unit]
// 월봉에는 120개월 평균이 없다
export const averagesOf = ({ interval }: Values) =>
  interval === 'month' ? ['5', '20', '60'] : ['5', '20', '60', '120']

// 맞으면 빈 문자열, 틀리면 안내 문구를 돌려준다. 입력 칸, 주소, 저장된 값에 같은 확인을 쓴다
type Check = (value: string, values: Values) => string

const int =
  (name: string, min: number, max: number): Check =>
  (value) =>
    /^\d+$/.test(value) && Number(value) >= min && Number(value) <= max
      ? ''
      : `${name}: ${min}부터 ${max}까지의 정수를 넣어 주세요.`
const upToMax =
  (name: string): Check =>
  (value, values) =>
    int(name, 1, unitOf(values).max)(value, values)
const among =
  (allowed: (values: Values) => string[]): Check =>
  (value, values) =>
    allowed(values).includes(value) ? '' : '목록에서 골라 주세요.'
const oneOf = (...allowed: string[]) => among(() => allowed)

const interval = oneOf(...Object.keys(UNITS))
const within = upToMax('기간')
const minCount: Check = (value, values) => {
  const limit = within(values.within, values) ? undefined : Number(values.within)
  return value === '' || !int('', 1, limit ?? Infinity)(value, values)
    ? ''
    : `횟수: 비우거나 1부터 ${limit ?? unitOf(values).max}까지의 정수를 넣어 주세요. 기간보다 클 수 없습니다.`
}
const ratio: Check = (value) =>
  /^\d+(\.\d{1,4})?$/.test(value) && Number(value) > 0 && Number(value) <= 1_000_000
    ? ''
    : '평균 대비 거래량: 0보다 크고 1,000,000 이하인 숫자를 넣어 주세요. 소수는 4자리까지입니다.'
const rate: Check = (value) =>
  /^-?\d+(\.\d{1,4})?$/.test(value) && Math.abs(Number(value)) <= 1_000_000
    ? ''
    : '등락률: 3이나 -1.5처럼 -1,000,000부터 1,000,000까지의 숫자를 넣어 주세요. 소수는 4자리까지입니다.'

const no120 = (values: Values) => (values.interval === 'month' ? ' 월봉에서는 120개월 평균을 고를 수 없습니다.' : '')
const count = (values: Values) => Number(values.minCount || 1)

type Definition = {
  name: string
  // 기준일 하루만 보는 조건
  atDate?: boolean
  initial: Values
  tip?: (values: Values) => string
  checks: Record<string, Check>
  // POST /api/screener의 본문에 넣을 값
  request: (values: Values) => Record<string, unknown>
}

export type Key =
  | 'candle' | 'volume' | 'change' | 'bullishStreak' | 'risingStreak' | 'psychology'
  | 'rs' | 'gap' | 'aboveMa50' | 'goldenCross' | 'sector'

export const DEFINITIONS: Record<Key, Definition> = {
  candle: {
    name: '양봉, 음봉',
    initial: { interval: 'day', within: '1', candle: 'bullish', minCount: '' },
    tip: () => '양봉은 종가가 시가보다 높은 봉, 음봉은 낮은 봉입니다. 횟수를 비우면 1번입니다.',
    checks: { interval, within, candle: oneOf('bullish', 'bearish'), minCount },
    request: (v) => ({
      candle: { interval: v.interval, within: Number(v.within), type: v.candle, minCount: count(v) },
    }),
  },
  volume: {
    name: '거래량 급증',
    initial: { interval: 'day', within: '5', average: '20', ratio: '2', candle: 'bullish', minCount: '' },
    tip: (v) =>
      '양봉과 거래량은 같은 봉 기준이고, 평균에 그 봉은 넣지 않습니다. 횟수를 비우면 1번입니다.' +
      (v.interval === 'day' ? '' : ' 끝나지 않은 봉은 기준일까지의 거래량만 셉니다.') +
      no120(v),
    checks: { interval, within, average: among(averagesOf), ratio, candle: oneOf('bullish', 'bearish', 'any'), minCount },
    request: (v) => ({
      volume: {
        interval: v.interval,
        within: Number(v.within),
        average: Number(v.average),
        minRatio: Number(v.ratio),
        candle: v.candle === 'any' ? undefined : v.candle,
        minCount: count(v),
      },
    }),
  },
  change: {
    name: '등락률',
    initial: { interval: 'day', within: '1', rate: '3', minCount: '' },
    tip: () => '직전 봉의 종가와 비교합니다. 횟수를 비우면 1번입니다.',
    checks: { interval, within, rate, minCount },
    request: (v) => ({
      change: { interval: v.interval, within: Number(v.within), minRate: Number(v.rate), minCount: count(v) },
    }),
  },
  bullishStreak: {
    name: '연속 양봉',
    atDate: true,
    initial: { interval: 'day', min: '7' },
    checks: { interval, min: int('연속 기간', 2, 20) },
    request: (v) => ({ bullishStreak: { interval: v.interval, min: Number(v.min) } }),
  },
  risingStreak: {
    name: '연속 상승',
    atDate: true,
    initial: { interval: 'day', min: '5' },
    tip: () => '종가가 직전 봉보다 높은 봉이 이어진 개수입니다.',
    checks: { interval, min: int('연속 기간', 2, 20) },
    request: (v) => ({ risingStreak: { interval: v.interval, min: Number(v.min) } }),
  },
  psychology: {
    name: '투자심리도',
    atDate: true,
    initial: { interval: 'day', value: '75', side: 'min' },
    tip: () =>
      '최근 12개 봉 중 종가가 직전 봉보다 오른 봉의 비율입니다. 기준일에 거래가 없던 종목은 나오지 않습니다.',
    checks: { interval, value: int('투자심리도', 0, 100), side: oneOf('min', 'max') },
    request: (v) => ({ psychology: { interval: v.interval, [v.side]: Number(v.value) } }),
  },
  rs: {
    name: 'RS',
    atDate: true,
    initial: { min: '80' },
    checks: { min: int('RS', 1, 99) },
    request: (v) => ({ minRs: Number(v.min) }),
  },
  gap: {
    name: '신고가까지 남은 거리',
    atDate: true,
    initial: { max: '5' },
    checks: { max: int('거리', 0, 100) },
    request: (v) => ({ maxGap: Number(v.max) }),
  },
  aboveMa50: {
    name: '이동평균선 위',
    atDate: true,
    initial: { interval: 'day' },
    checks: { interval },
    request: (v) => ({ aboveMa50: { interval: v.interval } }),
  },
  goldenCross: {
    name: '골든크로스',
    initial: { interval: 'day', short: '20', long: '60', value: '5', side: 'max' },
    tip: (v) =>
      (v.interval === 'day'
        ? '넘은 날을 1일로 세고, 기준일에도 위에 있는 종목만 나옵니다. 최근 250거래일 안에 넘은 것만 찾습니다.'
        : `넘은 ${unitOf(v).name}을 1로 세고, 기준일에도 위에 있는 종목만 나옵니다. 최근 250거래일(약 ${unitOf(v).max}개 ${unitOf(v).name}) 안에 넘은 것만 찾습니다.`) +
      no120(v),
    checks: {
      interval,
      short: among((v) => averagesOf(v).slice(0, -1)),
      long: among((v) => averagesOf(v).filter((average) => Number(average) > Number(v.short))),
      value: upToMax('유지 기간'),
      side: oneOf('min', 'max'),
    },
    request: (v) => ({
      goldenCross: {
        interval: v.interval,
        short: Number(v.short),
        long: Number(v.long),
        [v.side]: Number(v.value),
      },
    }),
  },
  sector: {
    name: '산업군',
    initial: { id: '' },
    // 목록에 있는 번호인지는 목록을 받은 화면이 확인한다
    checks: { id: (value, values) => int('', 1, 2 ** 31 - 1)(value, values) && '산업군을 하나 골라 주세요.' },
    request: (v) => ({ sectorId: Number(v.id) }),
  },
}
export const KEYS = Object.keys(DEFINITIONS) as Key[]

export type Condition = readonly [Key, Values]

// 틀린 칸의 이름과 문구
export const errorsOf = ([key, values]: Condition) =>
  Object.entries(DEFINITIONS[key].checks).flatMap(([field, check]) => {
    const message = check(values[field], values)
    return message ? [{ field, message }] : []
  })

export const toRequest = (conditions: readonly Condition[]): Record<string, unknown> =>
  Object.assign({}, ...conditions.map(([key, values]) => DEFINITIONS[key].request(values)))

// 주소의 조건과 저장된 조건을 읽는다. 하나라도 틀리거나 같은 조건이 두 번 있으면 모두 버린다
export function parseConditions(text: string | null): Condition[] | undefined {
  try {
    const conditions = (JSON.parse(text ?? '') as [Key, Values][]).map(([key, values]): Condition => {
      if (typeof key !== 'string' || !Object.hasOwn(DEFINITIONS, key)) throw new Error('없는 조건')
      const fields = Object.keys(DEFINITIONS[key].initial)
      return [key, Object.fromEntries(fields.map((field) => [field, String(values[field])]))]
    })
    const unique = new Set(conditions.map(([key]) => key)).size === conditions.length
    return unique && conditions.every((condition) => errorsOf(condition).length === 0) ? conditions : undefined
  } catch {
    return undefined
  }
}

// 이름을 붙여 브라우저에 저장한 조건
export type SavedScreen = { name: string; conds: Condition[] }

const SCREENS = 'ml.screens'
export const SCREENS_MAX = 20
export const SCREENS_FULL = `${SCREENS_MAX}개까지 저장할 수 있습니다. 하나를 삭제한 뒤 저장해 주세요.`
export const SCREEN_NAME_MAX = 20
export const SAVE_FAILED = '브라우저에 저장하지 못했습니다. 이 화면을 닫으면 사라집니다.'

// 손상된 묶음과 이름이 겹치는 뒤쪽 묶음은 버린다. 조건은 주소의 조건과 같은 코드로 확인한다
function toScreens(saved: unknown): SavedScreen[] {
  const screens = new Map<string, SavedScreen>()
  for (const item of Array.isArray(saved) ? (saved as unknown[]) : []) {
    const { name, conds } = (item ?? {}) as Record<string, unknown>
    if (typeof name !== 'string' || !name.trim() || name.length > SCREEN_NAME_MAX || screens.has(name)) continue
    const conditions = parseConditions(JSON.stringify(conds))
    if (conditions?.length) screens.set(name, { name, conds: conditions })
  }
  return [...screens.values()].slice(0, SCREENS_MAX)
}

export const useScreens = () => useSaved(SCREENS, toScreens)
export const loadScreens = () => toScreens(load(SCREENS))
export const saveScreens = (screens: SavedScreen[]) => save(SCREENS, screens)

// 한 칸을 바꾼다. 그 값과 함께 쓸 수 없게 된 평균 기간도 맞춘다. 월봉에 없는 120을 바꿨으면 알릴 문구를 함께 준다
export function changeField(key: Key, before: Values, field: string, value: string): { values: Values; notice?: string } {
  const values = { ...before, [field]: value }
  if (key === 'goldenCross' && field === 'short' && Number(values.long) <= Number(value)) {
    values.long = averagesOf(values).find((average) => Number(average) > Number(value))!
  }
  if (value !== 'month') return { values }
  if (values.average === '120') {
    return {
      values: { ...values, average: '60' },
      notice: '월봉에는 120개월 평균이 없어 60개월 평균으로 바꿨습니다.',
    }
  }
  if (values.long === '120') {
    const short = values.short === '60' ? '20' : values.short
    return {
      values: { ...values, short, long: '60' },
      notice: `월봉에는 120개월 평균이 없어 ${short}개월선과 60개월선으로 바꿨습니다.`,
    }
  }
  return { values }
}
