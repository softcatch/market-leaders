import { average } from './ma.ts'
import type { ChartIndicator } from './types.ts'

export const psychology: ChartIndicator = {
  id: 'psychology',
  name: '투자심리도',
  placement: 'separate',
  defaultOn: false,
  showInMenu: true,
  defaultLines: [{ id: 'psychology12', period: 12, color: '#333d4b', visible: true }],
  // 첫 봉은 비교할 직전 봉이 없어 뺀다. 그래서 candles[i]가 직전 봉이다
  calculate: (candles, lines) =>
    lines.map(({ period }) =>
      average(candles.slice(1), period, ({ closePrice }, i) => (closePrice > candles[i].closePrice ? 100 : 0)),
    ),
}
