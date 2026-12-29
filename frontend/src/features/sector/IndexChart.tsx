import { useMemo, useState } from 'react'
import type { SectorSeries } from '../../shared/api/types.ts'
import { LineChart } from '../../shared/chart/LineChart.tsx'
import { Rate } from './parts.tsx'

const GROUP = '#16181a'
const BENCHMARK = '#9aa1a6'

type Props = { points: SectorSeries['points']; days: number; name: string; benchmark: string }

export function IndexChart({ points, days, name, benchmark }: Props) {
  const [hovered, setHovered] = useState<string>()

  // 두 선을 비교할 수 있게, 그룹 지수가 처음 있는 날부터 함께 그리고 그날을 100으로 맞춘다
  const { shown, lines } = useMemo(() => {
    const period = points.slice(-(days + 1))
    const start = period.findIndex(({ indexValue }) => indexValue !== null)
    const shown = period.slice(Math.max(0, start))
    const line = (color: string, key: 'indexValue' | 'benchmarkValue') => ({
      color,
      points: shown.map((point) => {
        const value = point[key]
        return { date: point.date, value: value === null ? null : (value / shown[0][key]!) * 100 }
      }),
    })
    return { shown, lines: [line(BENCHMARK, 'benchmarkValue'), line(GROUP, 'indexValue')] }
  }, [points, days])

  const first = shown.at(0)
  const day = shown.find(({ date }) => date === hovered) ?? shown.at(-1)
  return (
    <>
      <LineChart lines={lines} onHover={setHovered} />
      {first && first.indexValue !== null && day && (
        <div className="leg">
          <span>
            <i style={{ background: GROUP }} />
            {name} <Rate value={day.indexValue === null ? null : (day.indexValue / first.indexValue - 1) * 100} />
          </span>
          <span>
            <i style={{ background: BENCHMARK }} />
            {benchmark} <Rate value={(day.benchmarkValue / first.benchmarkValue - 1) * 100} />
          </span>
          <span className="dim">
            {first.date.replaceAll('-', '.')}부터 {day.date.replaceAll('-', '.')}까지
          </span>
        </div>
      )}
    </>
  )
}
