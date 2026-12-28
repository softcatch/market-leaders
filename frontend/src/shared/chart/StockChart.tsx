import {
  CandlestickSeries,
  createChart,
  HistogramSeries,
  type IChartApi,
  type IPriceLine,
  type ISeriesApi,
  LineSeries,
} from 'lightweight-charts'
import { useEffect, useEffectEvent, useMemo, useRef, useState } from 'react'
import type { Candle } from '../api/types.ts'
import { count, rate } from '../format.ts'
import { indicators } from './indicators/registry.ts'
import './StockChart.css'

type Props = {
  candles: Candle[] // 앞선 봉(warmup)도 들어 있다
  from?: string // 이날보다 앞선 봉은 이동평균 계산에만 쓰고 그리지 않는다
  view: { from?: string } // 새 객체를 받을 때마다 이날부터 마지막 봉까지 보여준다
  onReachStart: () => void
}

const UP = '#dc5054'
const DOWN = '#487cec'
const FLAT = '#7b8287'
const PANE = { price: 0, volume: 1, separate: 2 }
// 그린 첫 봉까지 이만큼 남으면 끝에 가까워진 것으로 본다
const NEAR_BARS = 30

const shown = indicators
  .filter(({ defaultOn }) => defaultOn)
  .map((indicator) => ({ ...indicator, lines: indicator.defaultLines.filter(({ visible }) => visible) }))

const priceFormat = { type: 'custom', formatter: count, minMove: 1 } as const
const volumeFormat = {
  type: 'custom',
  formatter: (v: number) =>
    v >= 1e6 ? `${(v / 1e6).toFixed(2)}M` : v >= 1e3 ? `${(v / 1e3).toFixed(0)}K` : String(Math.round(v)),
  minMove: 1,
} as const

type Drawn = {
  chart: IChartApi
  candle: ISeriesApi<'Candlestick'>
  volume: ISeriesApi<'Histogram'>
  lines: ISeriesApi<'Line'>[][] // shown과 같은 순서
  priceLine?: IPriceLine
}

export function StockChart({ candles, from, view, onReachStart }: Props) {
  const host = useRef<HTMLDivElement>(null)
  const priceLegend = useRef<HTMLDivElement>(null)
  const volumeLegend = useRef<HTMLDivElement>(null)
  const highMark = useRef<HTMLDivElement>(null)
  const lowMark = useRef<HTMLDivElement>(null)
  const drawn = useRef<Drawn>(null)
  // 끌기나 휠 한 번에 한 번만 알린다. 받지 못했을 때 끄는 동안 되풀이해 요청하지 않게 한다
  const armed = useRef(false)
  const lastWheel = useRef(0)
  const [hovered, setHovered] = useState<string>()

  const bars = useMemo(() => (from ? candles.filter(({ date }) => date >= from) : candles), [candles, from])
  const results = useMemo(() => shown.map((item) => item.calculate(candles, item.lines)), [candles])

  const drawMarks = useEffectEvent(() => {
    if (!drawn.current) return
    const { chart, candle } = drawn.current
    const scale = chart.timeScale()
    volumeLegend.current!.style.top = `${chart.panes()[0].getHeight() + 5}px`

    const range = scale.getVisibleLogicalRange()
    let high: Candle | undefined
    let low: Candle | undefined
    for (const bar of range ? bars.slice(Math.max(0, Math.ceil(range.from)), Math.max(0, Math.floor(range.to) + 1)) : []) {
      if (bar.highPrice !== null && bar.highPrice > (high?.highPrice ?? -Infinity)) high = bar
      if (bar.lowPrice !== null && bar.lowPrice < (low?.lowPrice ?? Infinity)) low = bar
    }
    const place = (mark: HTMLElement, bar: Candle | undefined, price: number | null, date: string | null, offset: number) => {
      const x = bar ? scale.timeToCoordinate(bar.date) : null
      const y = price === null ? null : candle.priceToCoordinate(price)
      if (!bar || price === null || x === null || y === null) {
        mark.textContent = ''
        return
      }
      const gap = rate((bars[bars.length - 1].closePrice / price - 1) * 100)
      mark.textContent = `${count(price)}원 (${gap}, ${(date ?? bar.date).slice(2).replaceAll('-', '.')})`
      const half = mark.offsetWidth / 2 + 4
      mark.style.left = `${Math.min(scale.width() - half, Math.max(half, x))}px`
      mark.style.top = `${y + offset}px`
    }
    place(highMark.current!, high, high?.highPrice ?? null, high?.highDate ?? null, -20)
    place(lowMark.current!, low, low?.lowPrice ?? null, low?.lowDate ?? null, 4)
  })

  // 왼쪽 위 값이 캔들을 가리지 않게 위를 비운다. 바꾼 배율은 다음 프레임에 그려진다
  const layout = useEffectEvent(() => {
    requestAnimationFrame(() => {
      const height = drawn.current?.chart.panes()[0].getHeight()
      if (!height) return
      const top = Math.min(0.45, (priceLegend.current!.offsetHeight + 34) / height)
      drawn.current!.candle.priceScale().applyOptions({ scaleMargins: { top, bottom: 0.09 } })
      requestAnimationFrame(drawMarks)
    })
  })

  const reachStart = useEffectEvent(onReachStart)

  useEffect(() => {
    const element = host.current!
    const chart = createChart(element, {
      autoSize: true,
      layout: {
        background: { color: '#fff' },
        textColor: FLAT,
        fontFamily: getComputedStyle(element).fontFamily,
        fontSize: 12,
        panes: { separatorColor: '#cfd3d6', enableResize: false },
      },
      grid: { vertLines: { color: '#f1f2f4' }, horzLines: { color: '#f1f2f4' } },
      rightPriceScale: { borderVisible: false, minimumWidth: 72 },
      timeScale: { borderColor: '#e3e5e8', rightOffset: 4, minBarSpacing: 0.2 },
      crosshair: {
        mode: 0,
        vertLine: { color: '#6b7280', style: 2, labelBackgroundColor: DOWN },
        horzLine: { color: '#6b7280', style: 2, labelBackgroundColor: DOWN },
      },
      localization: { locale: 'ko-KR', dateFormat: 'yyyy-MM-dd' },
    })
    const candle = chart.addSeries(CandlestickSeries, {
      upColor: UP, downColor: DOWN, wickUpColor: UP, wickDownColor: DOWN, borderVisible: false,
      priceFormat, lastValueVisible: false, priceLineVisible: false,
    })
    const volume = chart.addSeries(HistogramSeries, { priceFormat: volumeFormat, priceLineVisible: false }, PANE.volume)
    volume.priceScale().applyOptions({ scaleMargins: { top: 0.2, bottom: 0 } })
    const lines = shown.map((item) =>
      item.lines.map(({ color }) =>
        chart.addSeries(
          LineSeries,
          {
            color, lineWidth: 1, priceLineVisible: false, lastValueVisible: false, crosshairMarkerVisible: false,
            priceFormat: item.placement === 'volume' ? volumeFormat : priceFormat,
          },
          PANE[item.placement],
        ),
      ),
    )
    chart.panes()[0].setStretchFactor(72)
    chart.panes()[1].setStretchFactor(28)
    drawn.current = { chart, candle, volume, lines }

    chart.subscribeCrosshairMove(({ time }) => setHovered(time as string | undefined))
    chart.timeScale().subscribeVisibleLogicalRangeChange((range) => {
      requestAnimationFrame(drawMarks)
      if (!range) return
      if (range.from >= NEAR_BARS) armed.current = true
      else if (armed.current) {
        armed.current = false
        reachStart()
      }
    })
    const observer = new ResizeObserver(() => layout())
    observer.observe(element)
    // 글꼴이 늦게 오면 왼쪽 위 값의 높이가 달라진다
    document.fonts.ready.then(() => layout())
    return () => {
      observer.disconnect()
      chart.remove()
      drawn.current = null
    }
  }, [])

  useEffect(() => {
    const now = drawn.current!
    const scale = now.chart.timeScale()
    const range = scale.getVisibleLogicalRange()
    const first = now.volume.data()[0]?.time

    now.candle.setData(
      bars.map(({ date: time, openPrice: open, highPrice: high, lowPrice: low, closePrice: close }) =>
        open === null || high === null || low === null ? { time } : { time, open, high, low, close },
      ),
    )
    now.volume.setData(
      bars.map(({ date, volume, openPrice, closePrice }) => ({
        time: date, value: volume, color: closePrice >= (openPrice ?? closePrice) ? UP : DOWN,
      })),
    )
    results.forEach((result, i) =>
      result.forEach(({ points }, j) =>
        now.lines[i][j].setData(
          points.filter(({ date }) => date >= bars[0]?.date).map(({ date, value }) => ({ time: date, value })),
        ),
      ),
    )
    if (now.priceLine) now.candle.removePriceLine(now.priceLine)
    now.priceLine =
      bars.length > 0
        ? now.candle.createPriceLine({
            price: bars[bars.length - 1].closePrice, color: DOWN, lineWidth: 1, lineStyle: 1, axisLabelVisible: true, title: '',
          })
        : undefined

    // 앞에 봉이 붙으면 그만큼 옮겨, 보고 있던 위치와 확대를 그대로 둔다
    const added = bars.findIndex(({ date }) => date === first)
    if (range && added > 0) scale.setVisibleLogicalRange({ from: range.from + added, to: range.to + added })
    layout()
  }, [bars, results])

  const showView = useEffectEvent(() => {
    if (bars.length === 0) return
    const index = view.from ? bars.findIndex(({ date }) => date >= view.from!) : 0
    const start = Math.max(0, Math.min(index, bars.length - 6))
    armed.current = false
    drawn.current!.chart
      .timeScale()
      .setVisibleLogicalRange({ from: start - 0.5, to: bars.length + (bars.length - start) * 0.04 + 0.5 })
  })
  useEffect(() => showView(), [view])

  const hoveredIndex = candles.findIndex(({ date }) => date === hovered)
  const index = hoveredIndex < 0 ? candles.length - 1 : hoveredIndex
  const bar = candles.at(index)
  const change = (price: number) => {
    if (index < 1) return null
    const text = rate((price / candles[index - 1].closePrice - 1) * 100)
    return <span style={{ margin: 0, color: text[0] === '+' ? UP : text[0] === '−' ? DOWN : FLAT }}> ({text})</span>
  }
  const lineValues = (placement: keyof typeof PANE) =>
    shown.flatMap((item, i) =>
      item.placement !== placement
        ? []
        : [{ ...item, lines: item.lines.map((line, j) => ({ ...line, value: results[i][j].points.find(({ date }) => date === bar?.date)?.value })) }],
    )

  return (
    <div
      className="stock-chart"
      onPointerDownCapture={() => (armed.current = true)}
      onWheelCapture={({ timeStamp }) => {
        if (timeStamp - lastWheel.current > 300) armed.current = true
        lastWheel.current = timeStamp
      }}
    >
      <div className="canvas" ref={host} />
      <div className="leg" ref={priceLegend} style={{ top: 4 }}>
        {bar &&
          (
            [
              ['시작', bar.openPrice],
              ['고가', bar.highPrice],
              ['저가', bar.lowPrice],
              ['종가', bar.closePrice],
            ] as const
          ).map(([name, price]) => (
            <span className="it" key={name}>
              {name} {price === null ? '-' : <>{count(price)}원{change(price)}</>}
            </span>
          ))}
        <br />
        {lineValues('price').map(({ id, name, lines }) => (
          <span key={id} style={{ margin: 0 }}>
            <span className="it">{name}</span>
            {lines.map(({ id, period, color, value }) => (
              <span className="it" key={id}>
                <i style={{ color }}>{period}</i>
                {value === undefined ? '-' : `${count(value)}원`}
              </span>
            ))}
          </span>
        ))}
      </div>
      <div className="leg" ref={volumeLegend}>
        {lineValues('volume').map(({ id, name, lines }) => (
          <span key={id} style={{ margin: 0 }}>
            {name}{' '}
            {lines.map(({ id, period, color }) => (
              <span key={id} style={{ color }}>
                {period}
              </span>
            ))}
          </span>
        ))}
        {bar && count(bar.volume)}
      </div>
      <div className="ext" ref={highMark} style={{ color: UP }} />
      <div className="ext" ref={lowMark} style={{ color: DOWN }} />
    </div>
  )
}
