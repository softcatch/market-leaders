import { createChart, type IChartApi, LineSeries } from 'lightweight-charts'
import { useEffect, useRef } from 'react'
import './StockChart.css'

type Point = { date: string; value: number | null }
type Props = {
  lines: { color: string; points: Point[] }[] // 새 배열을 받을 때마다 다시 그린다. 뒤에 있는 선이 위에 온다
  onHover: (date: string | undefined) => void
}

// 라이브러리는 값이 없는 날의 앞뒤를 이어 그리므로, 그 앞 점에서 다음 점까지를 투명하게 한다
const isBeforeGap = (points: Point[], i: number) =>
  points[i + 1]?.value === null && points.slice(i + 1).some(({ value }) => value !== null)

export function LineChart({ lines, onHover }: Props) {
  const host = useRef<HTMLDivElement>(null)
  const drawn = useRef<IChartApi>(null)

  useEffect(() => {
    const element = host.current!
    const chart = createChart(element, {
      autoSize: true,
      layout: {
        background: { color: '#fff' },
        textColor: '#7b8287',
        fontFamily: getComputedStyle(element).fontFamily,
        fontSize: 12,
      },
      grid: { vertLines: { visible: false }, horzLines: { color: '#eceef0' } },
      rightPriceScale: { borderVisible: false, scaleMargins: { top: 0.16, bottom: 0.08 } },
      timeScale: { borderColor: '#dfe2e4', lockVisibleTimeRangeOnResize: true },
      handleScroll: false,
      handleScale: false,
      crosshair: { mode: 0, horzLine: { visible: false, labelVisible: false } },
      localization: { locale: 'ko-KR', dateFormat: 'yyyy-MM-dd' },
    })
    drawn.current = chart
    return () => {
      chart.remove()
      drawn.current = null
    }
  }, [])

  useEffect(() => {
    const chart = drawn.current!
    const move = ({ time }: { time?: unknown }) => onHover(time as string | undefined)
    chart.subscribeCrosshairMove(move)
    return () => drawn.current?.unsubscribeCrosshairMove(move)
  }, [onHover])

  useEffect(() => {
    const chart = drawn.current!
    const series = lines.map(({ color, points }) => {
      const line = chart.addSeries(LineSeries, {
        color,
        lineWidth: 2,
        priceLineVisible: false,
        priceFormat: { type: 'custom', formatter: (value: number) => value.toFixed(0), minMove: 0.01 },
      })
      line.setData(
        points.map(({ date, value }, i) =>
          value === null
            ? { time: date }
            : { time: date, value, ...(isBeforeGap(points, i) && { color: 'rgba(0,0,0,0)' }) },
        ),
      )
      return line
    })
    chart.timeScale().fitContent()
    // 화면을 떠날 때는 차트가 먼저 지워진다
    return () => series.forEach((line) => drawn.current?.removeSeries(line))
  }, [lines])

  return (
    <div className="stock-chart">
      <div className="canvas" ref={host} />
    </div>
  )
}
