import {
  BaselineSeries,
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
import { ma } from './indicators/ma.ts'
import { psychology } from './indicators/psychology.ts'
import { indicators } from './indicators/registry.ts'
import { type ChartSettings, DEFAULTS } from './settings.ts'
import './StockChart.css'

type Props = {
  candles: Candle[] // 앞선 봉(warmup)도 들어 있다
  from?: string // 이날보다 앞선 봉은 이동평균 계산에만 쓰고 그리지 않는다
  view: { from?: string } // 새 객체를 받을 때마다 이날부터 마지막 봉까지 보여준다
  onReachStart: () => void
  settings: ChartSettings
  onResize: (size: ChartSettings['size']) => void
}

const UP = '#dc5054'
const DOWN = '#487cec'
const FLAT = '#7b8287'
const PANE = { price: 0, volume: 1, separate: 2 }
// 그린 첫 봉까지 이만큼 남으면 끝에 가까워진 것으로 본다
const NEAR_BARS = 30
// 영역의 최소 높이(px)
const MIN_HEIGHTS = [180, 56, 56]
const DOUBLE_TAP_MS = 500

const priceFormat = { type: 'custom', formatter: count, minMove: 1 } as const
const volumeFormat = {
  type: 'custom',
  formatter: (v: number) =>
    v >= 1e6 ? `${(v / 1e6).toFixed(2)}M` : v >= 1e3 ? `${(v / 1e3).toFixed(0)}K` : String(Math.round(v)),
  minMove: 1,
} as const

const quiet = { lineWidth: 1, priceLineVisible: false, lastValueVisible: false, crosshairMarkerVisible: false } as const
const percent = {
  ...quiet,
  priceFormat: { type: 'custom', formatter: (v: number) => `${Math.round(v)}%`, minMove: 1 },
  autoscaleInfoProvider: () => ({ priceRange: { minValue: 0, maxValue: 100 } }),
} as const
const CLEAR = 'rgba(0,0,0,0)'
// 기준선 바깥만 칠한다
const zone = (price: number, top: string, bottom: string) => ({
  ...percent,
  baseValue: { type: 'price', price } as const,
  topLineColor: CLEAR, bottomLineColor: CLEAR,
  topFillColor1: top, topFillColor2: top, bottomFillColor1: bottom, bottomFillColor2: bottom,
})

type Drawn = {
  chart: IChartApi
  candle: ISeriesApi<'Candlestick'>
  volume: ISeriesApi<'Histogram'>
  priceLine?: IPriceLine
  psychology: ISeriesApi<'Baseline' | 'Line'>[] // 껐으면 비어 있다
}

export function StockChart({ candles, from, view, onReachStart, settings, onResize }: Props) {
  const host = useRef<HTMLDivElement>(null)
  const priceLegend = useRef<HTMLDivElement>(null)
  const volumeLegend = useRef<HTMLDivElement>(null)
  const psychologyLegend = useRef<HTMLDivElement>(null)
  const upperGrip = useRef<HTMLDivElement>(null)
  const lowerGrip = useRef<HTMLDivElement>(null)
  const highMark = useRef<HTMLDivElement>(null)
  const lowMark = useRef<HTMLDivElement>(null)
  const drawn = useRef<Drawn>(null)
  // 끌기나 휠 한 번에 한 번만 알린다. 받지 못했을 때 끄는 동안 되풀이해 요청하지 않게 한다
  const armed = useRef(false)
  const lastWheel = useRef(0)
  // 누르고 있는 경계선. 0은 가격과 거래량 사이, 1은 거래량과 투자심리도 사이, -1은 없음
  const edge = useRef(-1)
  const lastTap = useRef(-Infinity)
  const [hovered, setHovered] = useState<string>()

  const bars = useMemo(() => (from ? candles.filter(({ date }) => date >= from) : candles), [candles, from])
  const shown = useMemo(
    () =>
      indicators
        .filter(({ defaultOn }) => defaultOn)
        .map((indicator) => {
          const lines =
            indicator.id === ma.id
              ? settings.ma.map((line) => ({ ...line, id: `ma${line.period}`, visible: true }))
              : indicator.defaultLines.filter(({ visible }) => visible)
          return { ...indicator, lines, results: indicator.calculate(candles, lines) }
        }),
    [candles, settings.ma],
  )
  const { psy, pn, ph, pl, size } = settings
  const psychologyPoints = useMemo(
    () => psychology.calculate(candles, [{ ...psychology.defaultLines[0], period: pn }])[0].points,
    [candles, pn],
  )

  const drawMarks = useEffectEvent(() => {
    if (!drawn.current) return
    const { chart, candle } = drawn.current
    const scale = chart.timeScale()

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
      const [height, volumeHeight = 0] = drawn.current?.chart.panes().map((pane) => pane.getHeight()) ?? []
      if (!height) return
      upperGrip.current!.style.top = `${height}px`
      volumeLegend.current!.style.top = `${height + 5}px`
      if (psy) {
        lowerGrip.current!.style.top = `${height + volumeHeight + 1}px`
        psychologyLegend.current!.style.top = `${height + volumeHeight + 7}px`
      }
      const top = Math.min(0.45, (priceLegend.current!.offsetHeight + 34) / height)
      drawn.current!.candle.priceScale().applyOptions({ scaleMargins: { top, bottom: 0.09 } })
      requestAnimationFrame(drawMarks)
    })
  })

  const reachStart = useEffectEvent(onReachStart)

  const edgeAt = (clientY: number) => {
    let y = clientY - host.current!.getBoundingClientRect().top
    // 라이브러리가 끌기를 받는 범위는 1px 경계선의 위아래 4px이다
    return drawn.current!.chart.panes().slice(0, -1).findIndex((pane) => {
      y -= pane.getHeight() + 1
      return y >= -5 && y < 4
    })
  }
  // 라이브러리가 옮긴 경계선을 그리기 전에 최소 높이까지 되돌린다
  const keepMinimum = useEffectEvent(() => {
    const k = edge.current
    if (k < 0) return
    const panes = drawn.current!.chart.panes()
    const ratios = panes.map((pane) => pane.getStretchFactor())
    const sum = (values: number[]) => values.reduce((total, value) => total + value, 0)
    const perPixel = sum(ratios) / sum(panes.map((pane) => pane.getHeight()))
    const both = ratios[k] + ratios[k + 1]
    // 창이 낮아져 두 영역의 최소 높이를 함께 지킬 수 없으면 끌기 전 비율로 되돌린다
    if (both < (MIN_HEIGHTS[k] + MIN_HEIGHTS[k + 1]) * perPixel) {
      panes.forEach((pane, i) => pane.setStretchFactor(size[psy ? 3 : 2][i]))
      return
    }
    const upper = Math.max(MIN_HEIGHTS[k] * perPixel, Math.min(both - MIN_HEIGHTS[k + 1] * perPixel, ratios[k]))
    if (upper !== ratios[k]) {
      panes[k].setStretchFactor(upper)
      panes[k + 1].setStretchFactor(both - upper)
    }
    layout()
  })
  const release = useEffectEvent(({ timeStamp }: Event) => {
    if (edge.current < 0) return
    edge.current = -1
    const mode = psy ? 3 : 2
    const ratios = drawn.current!.chart.panes().map((pane) => pane.getStretchFactor())
    const isTap = ratios.join() === size[mode].join()
    // 터치로 두 번 누르면 라이브러리가 dblclick을 막으므로 직접 센다
    const isDoubleTap = isTap && timeStamp - lastTap.current < DOUBLE_TAP_MS
    lastTap.current = isTap && !isDoubleTap ? timeStamp : -Infinity
    if (isDoubleTap) onResize({ ...size, [mode]: DEFAULTS.size[mode] })
    else if (!isTap) onResize({ ...size, [mode]: ratios })
  })

  useEffect(() => {
    const element = host.current!
    const chart = createChart(element, {
      autoSize: true,
      layout: {
        background: { color: '#fff' },
        textColor: FLAT,
        fontFamily: getComputedStyle(element).fontFamily,
        fontSize: 12,
        panes: { separatorColor: '#cfd3d6', separatorHoverColor: 'rgba(72,124,236,.18)' },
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
    drawn.current = { chart, candle, volume, psychology: [] }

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
    // 라이브러리는 html에서 듣는다. document에서 들어 라이브러리가 옮긴 다음에 받는다
    const onMove = () => keepMinimum()
    const onRelease = (event: Event) => release(event)
    for (const type of ['mousemove', 'touchmove']) document.addEventListener(type, onMove)
    for (const type of ['mouseup', 'touchend']) document.addEventListener(type, onRelease)
    return () => {
      for (const type of ['mousemove', 'touchmove']) document.removeEventListener(type, onMove)
      for (const type of ['mouseup', 'touchend']) document.removeEventListener(type, onRelease)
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
  }, [bars])

  // 이동평균선과 거래량 이동평균선. 선을 더하거나 빼면 왼쪽 위 값의 높이도 달라진다
  useEffect(() => {
    const { chart } = drawn.current!
    const series = shown.flatMap(({ placement, lines, results }) =>
      lines.map(({ color }, i) => {
        const line = chart.addSeries(
          LineSeries,
          { ...quiet, color, priceFormat: placement === 'volume' ? volumeFormat : priceFormat },
          PANE[placement],
        )
        line.setData(
          results[i].points
            .filter(({ date }) => date >= bars[0]?.date)
            .map(({ date, value }) => ({ time: date, value })),
        )
        return line
      }),
    )
    layout()
    return () => {
      // 화면을 떠날 때는 차트가 먼저 지워진다
      if (drawn.current) for (const line of series) chart.removeSeries(line)
    }
  }, [bars, shown])

  useEffect(() => {
    if (!psy) return
    const { chart } = drawn.current!
    const line = chart.addSeries(LineSeries, { ...percent, color: psychology.defaultLines[0].color }, PANE.separate)
    for (const price of [ph, pl])
      line.createPriceLine({ price, color: '#9aa1a6', lineWidth: 1, lineStyle: 2, axisLabelVisible: true, title: '' })
    line.priceScale().applyOptions({ scaleMargins: { top: 0.08, bottom: 0.08 } })
    const series = [
      chart.addSeries(BaselineSeries, zone(ph, 'rgba(224,85,90,.18)', CLEAR), PANE.separate),
      chart.addSeries(BaselineSeries, zone(pl, CLEAR, 'rgba(74,129,238,.18)'), PANE.separate),
      line,
    ]
    drawn.current!.psychology = series
    return () => {
      // 화면을 떠날 때는 차트가 먼저 지워진다. 비어 있는 영역은 라이브러리가 없앤다
      if (!drawn.current) return
      for (const item of series) chart.removeSeries(item)
      drawn.current.psychology = []
    }
  }, [psy, ph, pl])

  useEffect(() => {
    const data = psychologyPoints
      .filter(({ date }) => date >= bars[0]?.date)
      .map(({ date, value }) => ({ time: date, value }))
    for (const series of drawn.current!.psychology) series.setData(data)
  }, [bars, psychologyPoints, psy, ph, pl])

  // 기준을 바꾸면 투자심리도 영역이 새로 생기므로 높이를 다시 맞춘다
  useEffect(() => {
    drawn.current!.chart.panes().forEach((pane, i) => pane.setStretchFactor(size[psy ? 3 : 2][i]))
    layout()
  }, [size, psy, ph, pl])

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
  const psychologyValue = psychologyPoints.find(({ date }) => date === bar?.date)?.value
  const change = (price: number) => {
    if (index < 1) return null
    const text = rate((price / candles[index - 1].closePrice - 1) * 100)
    return <span style={{ margin: 0, color: text[0] === '+' ? UP : text[0] === '−' ? DOWN : FLAT }}> ({text})</span>
  }
  const lineValues = (placement: keyof typeof PANE) =>
    shown.flatMap((item) =>
      item.placement !== placement
        ? []
        : [{ ...item, lines: item.lines.map((line, j) => ({ ...line, value: item.results[j].points.find(({ date }) => date === bar?.date)?.value })) }],
    )

  return (
    <div
      className="stock-chart"
      onPointerDownCapture={({ clientY }) => {
        armed.current = true
        edge.current = edgeAt(clientY)
      }}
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
            {lines.length > 0 && <span className="it">{name}</span>}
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
      {psy && (
        <div className="leg" ref={psychologyLegend}>
          {psychology.name} {pn}{' '}
          <b>
            {psychologyPoints.length === 0
              ? '봉이 부족해 계산할 수 없습니다'
              : psychologyValue !== undefined && `${Math.round(psychologyValue)}%`}
          </b>
        </div>
      )}
      <div className="grip" ref={upperGrip} />
      {psy && <div className="grip" ref={lowerGrip} />}
      <div className="ext" ref={highMark} style={{ color: UP }} />
      <div className="ext" ref={lowMark} style={{ color: DOWN }} />
    </div>
  )
}
