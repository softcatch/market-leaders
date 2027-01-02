import { load, save, useSaved } from '../../shared/storage.ts'

type Unit = 'day' | 'week' | 'month'
export type Values = Record<string, string>

// period는 기간, count는 개수, average는 평균을 셀 때 쓰는 말. max는 기간의 최댓값
export const UNITS: Record<Unit, { name: string; period: string; count: string; average: string; max: number }> = {
  day: { name: '일봉', period: '거래일', count: '일', average: '일', max: 250 },
  week: { name: '주봉', period: '개 주봉', count: '개 주봉', average: '주', max: 52 },
  month: { name: '월봉', period: '개 월봉', count: '개 월봉', average: '개월', max: 12 },
}
// RS와 신고가까지는 봉 단위가 없고 거래일로 센다
export const unitOf = ({ interval = 'day' }: Values) => UNITS[interval as Unit]
// "이상인 날이 있음"처럼 봉 하나를 가리키는 말
export const barOf = (values: Values) => (unitOf(values) === UNITS.day ? '날' : unitOf(values).name)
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
const among =
  (allowed: (values: Values) => string[]): Check =>
  (value, values) =>
    allowed(values).includes(value) ? '' : '목록에서 골라 주세요.'
const oneOf = (...allowed: string[]) => among(() => allowed)

const interval = oneOf(...Object.keys(UNITS))
const within: Check = (value, values) => int('기간', 1, unitOf(values).max)(value, values)
const upToWithin =
  (name: string): Check =>
  (value, values) => {
    const limit = within(values.within, values) ? undefined : Number(values.within)
    return value === '' || !int('', 1, limit ?? Infinity)(value, values)
      ? ''
      : `${name}: 비우거나 1부터 ${limit ?? unitOf(values).max}까지의 정수를 넣어 주세요. 기간보다 클 수 없습니다.`
  }
const minCount = upToWithin('횟수')
const ratio: Check = (value) =>
  /^\d+(\.\d{1,4})?$/.test(value) && Number(value) > 0 && Number(value) <= 1_000_000
    ? ''
    : '평균 대비 거래량: 0보다 크고 1,000,000 이하인 숫자를 넣어 주세요. 소수는 4자리까지입니다.'
const rate: Check = (value) =>
  /^-?\d+(\.\d{1,4})?$/.test(value) && Math.abs(Number(value)) <= 1_000_000
    ? ''
    : '등락률: 3이나 -1.5처럼 -1,000,000부터 1,000,000까지의 숫자를 넣어 주세요. 소수는 4자리까지입니다.'

const no120 = (values: Values) => (values.interval === 'month' ? ' 월봉에서는 120개월 평균을 고를 수 없습니다.' : '')
const onlyAsOf = (values: Values) =>
  unitOf(values) === UNITS.day
    ? '기간이 1이면 기준일만 봅니다.'
    : `기간이 1이면 기준일이 든 ${unitOf(values).name}만 봅니다.`
const streakTip = (values: Values) =>
  `${onlyAsOf(values)} 먼저 시작했어도 기간 안에 정한 ${
    unitOf(values) === UNITS.day ? '일수 이상 이어진 날이' : `수 이상 이어진 ${unitOf(values).name}이`
  } 있으면 찾습니다.`
const count = (values: Values) => Number(values.minCount || 1)

// 연속 조건과 골든크로스의 처음 기간은 봉 단위마다 다르다
const LONG: Values = { day: '30', week: '20', month: '5' }
const initialWithin = (key: Key, interval: string) =>
  ['bullishStreak', 'risingStreak', 'goldenCross'].includes(key) ? LONG[interval] : DEFINITIONS[key].initial.within

type Definition = {
  name: string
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
    initial: { interval: 'day', within: LONG.day, min: '7' },
    tip: streakTip,
    checks: { interval, within, min: int('연속 기간', 2, 20) },
    request: (v) => ({ bullishStreak: { interval: v.interval, within: Number(v.within), min: Number(v.min) } }),
  },
  risingStreak: {
    name: '연속 상승',
    initial: { interval: 'day', within: LONG.day, min: '5' },
    tip: streakTip,
    checks: { interval, within, min: int('연속 기간', 2, 20) },
    request: (v) => ({ risingStreak: { interval: v.interval, within: Number(v.within), min: Number(v.min) } }),
  },
  psychology: {
    name: '투자심리도',
    initial: { interval: 'day', within: '1', value: '75', side: 'min' },
    tip: (v) =>
      `${onlyAsOf(v)} 투자심리도는 12개 봉 중 종가가 직전 봉보다 오른 봉의 비율입니다. 거래가 없던 ${v.interval === 'day' ? '날' : '봉'}은 보지 않습니다.`,
    checks: { interval, within, value: int('투자심리도', 0, 100), side: oneOf('min', 'max') },
    request: (v) => ({ psychology: { interval: v.interval, within: Number(v.within), [v.side]: Number(v.value) } }),
  },
  rs: {
    name: 'RS',
    initial: { within: '1', min: '80' },
    tip: (v) => `${onlyAsOf(v)} 지난 날은 그날의 RS로 봅니다.`,
    checks: { within, min: int('RS', 1, 99) },
    request: (v) => ({ minRs: Number(v.min), minRsWithin: Number(v.within) }),
  },
  gap: {
    name: '신고가까지 남은 거리',
    initial: { within: '1', max: '5' },
    tip: (v) => `${onlyAsOf(v)} 지난 날은 그날의 신고가까지 남은 거리로 봅니다.`,
    checks: { within, max: int('거리', 0, 100) },
    request: (v) => ({ maxGap: Number(v.max), maxGapWithin: Number(v.within) }),
  },
  // 이름의 50은 50일선뿐이던 때의 것이다. 저장된 조건, 주소, API가 쓰고 있어 그대로 둔다
  aboveMa50: {
    name: '이동평균선 위',
    initial: { interval: 'day', within: '1', average: '60' },
    tip: (v) => `${onlyAsOf(v)} 봉이 고른 수보다 적은 종목은 나오지 않습니다.${no120(v)}`,
    checks: { interval, within, average: among(averagesOf) },
    request: (v) => ({
      aboveMa50: { interval: v.interval, within: Number(v.within), average: Number(v.average) },
    }),
  },
  goldenCross: {
    name: '골든크로스',
    initial: { interval: 'day', within: LONG.day, short: '20', long: '60', min: '' },
    tip: (v) =>
      `넘은 ${v.interval === 'day' ? '날을 1일' : `${unitOf(v).name}을 1`}로 세고, 기준일에도 위에 있는 종목만 나옵니다. 넘은 지를 비우면 기간 안에 넘은 종목을 모두 찾습니다.${no120(v)}`,
    checks: {
      interval,
      within,
      short: among((v) => averagesOf(v).slice(0, -1)),
      long: among((v) => averagesOf(v).filter((average) => Number(average) > Number(v.short))),
      min: upToWithin('넘은 지'),
    },
    request: (v) => ({
      goldenCross: {
        interval: v.interval,
        short: Number(v.short),
        long: Number(v.long),
        min: Number(v.min || 1),
        // 기간이 한도면 서버가 보는 최근 250거래일 전체다
        max: Number(v.within) === unitOf(v).max ? undefined : Number(v.within),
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

// 조건이 실제로 찾은 기간
export function periodOf([key, values]: Condition) {
  const { name, period, max } = unitOf(values)
  const isDay = unitOf(values) === UNITS.day
  if (Number(values.within) === 1) return isDay ? '기준일만' : `기준일이 든 ${name}만`
  if (key === 'goldenCross' && Number(values.within) === max) {
    return `최근 250거래일${isDay ? '' : `(약 ${max}${period})`}`
  }
  return `최근 ${Number(values.within)}${period}`
}

const isMa50 = ([key, { average = '50' }]: Condition) => key === 'aboveMa50' && String(average) === '50'

// 기간과 이동평균선 선택이 없던 때의 조건을 지금 모양으로 바꾼다
function upgrade(key: Key, values: Values): Values {
  if (key === 'goldenCross' && 'side' in values) {
    const { side, value, ...rest } = values
    if (side === 'max') return { ...rest, within: value, min: '' }
    if (side === 'min') return { ...rest, within: String(unitOf(values).max), min: value }
  }
  return { within: '1', ...values, ...(isMa50([key, values]) && { average: '60' }) }
}

// 주소의 조건과 저장된 조건을 읽는다. 예전 모양도 읽는다. 하나라도 틀리거나 같은 조건이 두 번 있으면 모두 버린다
export function parseConditions(text: string | null): Condition[] | undefined {
  try {
    const conditions = (JSON.parse(text ?? '') as [Key, Values][]).map(([key, values]): Condition => {
      if (typeof key !== 'string' || !Object.hasOwn(DEFINITIONS, key)) throw new Error('없는 조건')
      const fields = Object.keys(DEFINITIONS[key].initial)
      const upgraded = upgrade(key, values)
      return [key, Object.fromEntries(fields.map((field) => [field, String(upgraded[field])]))]
    })
    const unique = new Set(conditions.map(([key]) => key)).size === conditions.length
    return unique && conditions.every((condition) => errorsOf(condition).length === 0) ? conditions : undefined
  } catch {
    return undefined
  }
}

// 50일선을 60일선으로 바꿔 열었을 때 알릴 문구
export function ma50Notice(text: string | null) {
  const old = parseConditions(text) && (JSON.parse(text!) as Condition[]).find(isMa50)
  if (!old) return ''
  const { average } = unitOf(old[1])
  return `50${average}선은 고를 수 없어 60${average}선으로 바꿨습니다.`
}

// 이름을 붙여 브라우저에 저장한 조건. 열 때마다 50일선을 알릴 수 있게 conds는 저장된 모양 그대로 둔다
export type SavedScreen = { name: string; conds: unknown }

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
    if (parseConditions(JSON.stringify(conds))?.length) screens.set(name, { name, conds })
  }
  return [...screens.values()].slice(0, SCREENS_MAX)
}

export const useScreens = () => useSaved(SCREENS, toScreens)
export const loadScreens = () => toScreens(load(SCREENS))
export const saveScreens = (screens: SavedScreen[]) => save(SCREENS, screens)

const to = (number: string) => `${number}${/[036]$/.test(number) ? '으로' : '로'}`

// 한 칸을 바꾼다. 봉 단위를 바꾸면 기간과, 그 값과 함께 쓸 수 없게 된 칸도 맞추고 알릴 문구를 함께 준다
export function changeField(key: Key, before: Values, field: string, value: string): { values: Values; notice?: string } {
  const values = { ...before, [field]: value }
  if (key === 'goldenCross' && field === 'short' && Number(values.long) <= Number(value)) {
    values.long = averagesOf(values).find((average) => Number(average) > Number(value))!
  }
  if (field !== 'interval') return { values }

  const notices: string[] = []
  const { name, max } = unitOf(values)
  // 처음 값 그대로 둔 기간은 새 봉 단위의 처음 값이 된다
  if (Number(before.within) === Number(initialWithin(key, before.interval))) values.within = initialWithin(key, value)
  if (Number(values.within) > max) {
    values.within = String(max)
    notices.push(`${name}은 ${max}까지라 기간을 ${to(values.within)} 바꿨습니다.`)
  }

  const line = key === 'goldenCross' ? 'long' : 'average'
  if (value === 'month' && values[line] === '120') {
    values[line] = '60'
    if (values.short === '60') values.short = '20'
    const changed =
      key === 'goldenCross' ? `${values.short}개월선과 60개월선` : key === 'aboveMa50' ? '60개월선' : '60개월 평균'
    notices.push(
      notices.length > 0
        ? '120개월 평균은 없어 60개월로 바꿨습니다.'
        : `월봉에는 120개월 평균이 없어 ${changed}으로 바꿨습니다.`,
    )
  }

  const [limited, label] = key === 'goldenCross' ? ['min', "'넘은 지'는"] : ['minCount', '횟수는']
  if (!within(values.within, values) && /^\d+$/.test(values[limited]) && Number(values[limited]) > Number(values.within)) {
    values[limited] = String(Number(values.within))
    notices.push(`${label} 기간보다 클 수 없어 ${to(values[limited])} 바꿨습니다.`)
  }
  return { values, notice: notices.join(' ') }
}
