import type { Candle } from '../../api/types.ts'
import type { ChartIndicator, IndicatorLine } from './types.ts'

export function average(candles: Candle[], period: number, valueOf: (candle: Candle, index: number) => number): IndicatorLine {
  const points: IndicatorLine['points'] = []
  let sum = 0
  candles.forEach((candle, i) => {
    sum += valueOf(candle, i)
    if (i >= period) sum -= valueOf(candles[i - period], i - period)
    if (i >= period - 1) points.push({ date: candle.date, value: sum / period })
  })
  return { points }
}

export const ma: ChartIndicator = {
  id: 'ma',
  name: '이동평균선',
  placement: 'price',
  defaultOn: true,
  showInMenu: false,
  defaultLines: [
    { id: 'ma5', period: 5, color: '#2f9e5b', visible: true },
    { id: 'ma20', period: 20, color: '#d6343c', visible: true },
    { id: 'ma60', period: 60, color: '#ee8a2b', visible: true },
    { id: 'ma120', period: 120, color: '#7b3fb0', visible: true },
  ],
  calculate: (candles, lines) => lines.map(({ period }) => average(candles, period, ({ closePrice }) => closePrice)),
}
