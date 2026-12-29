import type { Candle } from '../../api/types.ts'

export interface LineSetting {
  id: string
  period: number
  color: string
  visible: boolean
}

// 값이 없는 봉은 넣지 않는다
export interface IndicatorLine {
  points: { date: string; value: number }[]
}

export interface ChartIndicator {
  id: string
  name: string
  placement: 'price' | 'volume' | 'separate' // 캔들 위, 거래량 위, 별도 영역
  defaultOn: boolean
  showInMenu: boolean
  defaultLines: LineSetting[]
  // 결과는 lines와 같은 순서다
  calculate(candles: Candle[], lines: LineSetting[]): IndicatorLine[]
}
