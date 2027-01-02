import type { StockSort } from './api/types.ts'
import { save, useSaved } from './storage.ts'

const KEY = 'ml.cols'

// 종목 표에서 켜고 끄는 열. 표를 쓰는 모든 화면이 같은 설정을 본다
export const COLUMNS = [
  { key: 'sector', saved: 'sec', label: '산업군' },
  { key: 'changeRate', saved: 'ch', label: '등락률' },
  { key: 'tradingValue', saved: 'val', label: '거래대금' },
  { key: 'volume', saved: 'vol', label: '거래량' },
  { key: 'volumeRatio', saved: 'ratio', label: '평균 대비 거래량' },
  { key: 'marketCap', saved: 'cap', label: '시가총액' },
] as const satisfies { key: StockSort; saved: string; label: string }[]

type Column = (typeof COLUMNS)[number]['saved']
const DEFAULTS: Column[] = ['sec', 'ch']

const toColumns = (saved: unknown): Column[] =>
  Array.isArray(saved) ? COLUMNS.map((column) => column.saved).filter((column) => saved.includes(column)) : DEFAULTS

export const useColumns = () => useSaved(KEY, toColumns)

export const saveColumns = (columns: Column[]) => save(KEY, columns)
