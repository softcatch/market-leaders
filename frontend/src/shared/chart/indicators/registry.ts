import { ma } from './ma.ts'
import type { ChartIndicator } from './types.ts'
import { volumeMa } from './volumeMa.ts'

export const indicators: ChartIndicator[] = [ma, volumeMa]
