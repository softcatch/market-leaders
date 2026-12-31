import { candlesQuery } from '../../shared/api/queries.ts'

export type Interval = 'day' | 'week' | 'month' | 'year'

// 이동평균선의 가장 긴 기간과 같다
export const WARMUP = 300

// 그달에 같은 날이 없으면 그달의 마지막 날이다
export function monthsBefore(date: string, months: number) {
  const time = new Date(date)
  const day = time.getUTCDate()
  time.setUTCMonth(time.getUTCMonth() - months)
  if (time.getUTCDate() !== day) time.setUTCDate(0)
  return time.toISOString().slice(0, 10)
}
export const dayBefore = (date: string) => new Date(Date.parse(date) - 86_400_000).toISOString().slice(0, 10)

// 일봉은 최근 1년만 먼저 받고, 나머지 봉은 전체를 받는다
export const firstDay = (interval: Interval, asOf: string) => (interval === 'day' ? monthsBefore(asOf, 12) : undefined)
export const firstCandles = (code: string, interval: Interval, asOf: string) => {
  const from = firstDay(interval, asOf)
  return candlesQuery(code, from ? { interval, from, warmup: WARMUP } : { interval })
}
