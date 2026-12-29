import { expect, test } from 'vitest'
import type { Candle } from '../api/types.ts'
import { indicators } from './indicators/registry.ts'
import type { LineSetting } from './indicators/types.ts'

const candle = (day: number, closePrice: number, volume: number): Candle => ({
  date: `2026-03-${String(day).padStart(2, '0')}`,
  openPrice: 1, highPrice: 1, lowPrice: 1, closePrice, volume, highDate: null, lowDate: null,
})
// id나 화면에 나오는 이름으로 찾는다
const find = (id: string) => {
  const indicator = indicators.find((item) => item.id === id || item.name === id)
  if (!indicator) throw new Error(`"${id}" 지표가 없다`)
  return indicator
}
const line = (period: number): LineSetting => ({ id: `l${period}`, period, color: '#000000', visible: true })

test('이동평균은 거래 없는 날의 종가도 넣고, 봉이 부족한 앞부분은 값이 없다', () => {
  const candles = [1, 2, 3, 4, 5, 9].map((close, i) => candle(i + 1, close, 0))
  candles[2] = { ...candles[2], openPrice: null, highPrice: null, lowPrice: null }

  const [five, seven] = find('ma').calculate(candles, [line(5), line(7)])
  expect(five.points).toEqual([
    { date: '2026-03-05', value: 3 },
    { date: '2026-03-06', value: 4.6 },
  ])
  expect(seven.points).toEqual([])
})

test('기본 이동평균선은 5, 20, 60, 120봉이고 거래량 이동평균선은 거래량의 20봉 평균이다', () => {
  expect(find('ma').defaultLines.map(({ period }) => period)).toEqual([5, 20, 60, 120])

  const volumeMa = find('volumeMa')
  const candles = Array.from({ length: 21 }, (_, i) => candle(i + 1, 1000, i + 1))
  expect(volumeMa.calculate(candles, volumeMa.defaultLines).map(({ points }) => points)).toEqual([
    [
      { date: '2026-03-20', value: 10.5 },
      { date: '2026-03-21', value: 11.5 },
    ],
  ])
})

test('투자심리도는 최근 12봉 중 직전 봉보다 종가가 오른 봉의 비율이고, 비교할 직전 봉까지 13봉이 없으면 값이 없다', () => {
  // 보합 2번, 하락 1번, 상승 9번 뒤에 한 번 더 오른다. 시가는 모두 1이라 양봉을 세면 100%가 된다
  const closes = [10, 10, 11, 12, 13, 13, 12, 13, 14, 15, 16, 17, 18, 19]
  const candles = closes.map((close, i) => candle(i + 1, close, 0))
  const psychology = find('투자심리도')

  expect(psychology.calculate(candles, [line(12)])[0].points).toEqual([
    { date: '2026-03-13', value: 75 },
    { date: '2026-03-14', value: expect.closeTo((10 / 12) * 100) },
  ])
  expect(psychology.calculate(candles.slice(0, 12), [line(12)])[0].points).toEqual([])
})
