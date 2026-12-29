import { average } from './ma.ts'
import type { ChartIndicator } from './types.ts'

export const volumeMa: ChartIndicator = {
  id: 'volumeMa',
  name: '거래량',
  placement: 'volume',
  defaultOn: true,
  showInMenu: false,
  defaultLines: [{ id: 'volumeMa20', period: 20, color: '#487cec', visible: true }],
  calculate: (candles, lines) => lines.map(({ period }) => average(candles, period, ({ volume }) => volume)),
}
