import { save, useSaved } from '../storage.ts'
import { ma } from './indicators/ma.ts'
import { psychology } from './indicators/psychology.ts'
import type { LineSetting } from './indicators/types.ts'

const KEY = 'ml.chart'
export const MAX_LINES = 10

export type ChartSettings = {
  ma: Pick<LineSetting, 'period' | 'color'>[] // 이동평균선. 모두 빼면 비어 있다
  psy: boolean
  pn: number // 기간
  ph: number // 과열 기준
  pl: number // 침체 기준
  size: { 3: number[]; 2: number[] } // 영역 높이의 비율. 투자심리도를 켰을 때(3)와 껐을 때(2)를 따로 기억한다
}

export const DEFAULTS: ChartSettings = {
  ma: ma.defaultLines.map(({ period, color }) => ({ period, color })),
  psy: psychology.defaultOn,
  pn: psychology.defaultLines[0].period,
  ph: 75,
  pl: 25,
  size: { 3: [60, 21, 19], 2: [72, 28] },
}

// 넣을 수 없는 값이면 안내 문구, 아니면 빈 문자열
export function problemOf({ pn, ph, pl }: Pick<ChartSettings, 'pn' | 'ph' | 'pl'>) {
  if (!Number.isInteger(pn) || pn < 5 || pn > 60) return '기간은 5에서 60 사이로 넣어 주세요.'
  if (![ph, pl].every((limit) => Number.isInteger(limit) && limit >= 0 && limit <= 100))
    return '기준은 0에서 100 사이 정수로 넣어 주세요.'
  return ph > pl ? '' : '과열 기준은 침체 기준보다 커야 합니다.'
}

export function problemOfPeriods(periods: number[]) {
  if (!periods.every((period) => Number.isInteger(period) && period >= 1 && period <= 300))
    return '기간은 1에서 300 사이로 넣어 주세요.'
  const repeated = periods.find((period, i) => periods.indexOf(period) !== i)
  return repeated === undefined ? '' : `${repeated}은 이미 있는 기간입니다.`
}

// 이동평균선이 없던 때의 저장값이거나 선이 잘못됐으면 선만 기본값으로 본다
function toLines(saved: unknown): ChartSettings['ma'] {
  if (!Array.isArray(saved) || saved.length > MAX_LINES) return DEFAULTS.ma
  const lines = saved.map((line) => ({ period: line?.period, color: line?.color }))
  const isColor = (color: unknown) => typeof color === 'string' && /^#[0-9a-f]{6}$/i.test(color)
  return lines.every(({ color }) => isColor(color)) && !problemOfPeriods(lines.map(({ period }) => period))
    ? lines
    : DEFAULTS.ma
}

const isSize = (size: unknown, length: number) =>
  Array.isArray(size) && size.length === length && size.every((ratio) => Number.isFinite(ratio) && ratio > 0)

// 이동평균선 말고 하나라도 잘못됐으면 전부 기본값으로 본다
function toSettings(saved: unknown): ChartSettings {
  const settings = saved as ChartSettings | null
  if (!settings || typeof settings.psy !== 'boolean' || problemOf(settings)) return DEFAULTS
  const { psy, pn, ph, pl, size } = settings
  return isSize(size?.[3], 3) && isSize(size[2], 2)
    ? { ma: toLines(settings.ma), psy, pn, ph, pl, size: { 3: size[3], 2: size[2] } }
    : DEFAULTS
}

export const useChartSettings = () => useSaved(KEY, toSettings)

export const saveChartSettings = (settings: ChartSettings) => save(KEY, settings)
