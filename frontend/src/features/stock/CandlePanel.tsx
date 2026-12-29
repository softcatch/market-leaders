import { useQueryClient } from '@tanstack/react-query'
import { useEffect, useRef, useState } from 'react'
import type { ApiResult } from '../../shared/api/client.ts'
import { candlesQuery, stockQuery } from '../../shared/api/queries.ts'
import type { Candle, Candles } from '../../shared/api/types.ts'
import { saveChartSettings, useChartSettings } from '../../shared/chart/settings.ts'
import { StockChart } from '../../shared/chart/StockChart.tsx'
import { showToast } from '../../shared/toast.ts'
import { dayBefore, firstDay, type Interval, monthsBefore, WARMUP } from './candleRange.ts'

// 조회 기간의 개월 수. 0은 전체다
const PERIODS = [
  [1, '1개월'],
  [3, '3개월'],
  [6, '6개월'],
  [12, '1년'],
  [60, '5년'],
  [0, '전체'],
] as const
const DEFAULT_PERIOD = { day: 6, week: 12, month: 60, year: 0 }

// 앞선 봉이 모자라면 가장 오래된 봉까지 받은 것이라 더 받을 구간이 없다
const unlessOldest = (candles: Candle[], from: string | undefined) =>
  from && candles.filter(({ date }) => date < from).length >= WARMUP ? from : undefined

type Props = {
  code: string
  asOf: string
  interval: Interval
  recent: Candle[]
  // 화면과 기준일이 다른 봉이 오면 실패한다
  load: (query: ReturnType<typeof candlesQuery>) => Promise<ApiResult<Candles>>
}

// 종목, 봉, 기준일이 바뀌면 key로 새로 만들어 이어 받은 구간이 섞이지 않게 한다
export function CandlePanel({ code, asOf, interval, recent, load }: Props) {
  const client = useQueryClient()
  const settings = useChartSettings()
  const recentFrom = firstDay(interval, asOf)
  // from은 지금까지 받은 구간의 첫날. 가장 오래된 봉까지 받았으면 없다
  const [older, setOlder] = useState(() => ({ candles: [] as Candle[], from: unlessOldest(recent, recentFrom) }))
  const candles =
    older.candles.length > 0 ? [...older.candles, ...recent.filter(({ date }) => date >= recentFrom!)] : recent

  const periodView = (months: number) => ({
    months,
    from: months ? monthsBefore(candles.at(-1)?.date ?? asOf, months) : undefined,
  })
  const [view, setView] = useState(() => periodView(DEFAULT_PERIOD[interval]))

  const mounted = useRef(false)
  useEffect(() => {
    mounted.current = true
    return () => {
      mounted.current = false
    }
  }, [])
  const loading = useRef(false)
  // 받은 구간보다 긴 기간을 눌렀을 때 그 개월 수
  const wanted = useRef<number>(null)

  const isLonger = (months: number | null, from: string) =>
    months !== null && (months === 0 || monthsBefore(asOf, months) < from)

  async function loadOlder() {
    if (loading.current || !older.from) return
    loading.current = true
    try {
      let from: string | undefined = older.from
      let loaded = older.candles
      do {
        const months = isLonger(wanted.current, from) ? wanted.current : null
        const start: string | undefined =
          months === null ? monthsBefore(from, 12) : months === 0 ? undefined : monthsBefore(asOf, months)
        const { data } = await load(
          candlesQuery(code, { interval, from: start, to: dayBefore(from), warmup: WARMUP }),
        )
        if (!mounted.current) return
        const receivedFrom: string = from
        loaded = [...data.candles, ...loaded.filter(({ date }) => date >= receivedFrom)]
        from = unlessOldest(data.candles, start)
        setOlder({ candles: loaded, from })
      } while (from && isLonger(wanted.current, from))
      if (wanted.current !== null) setView(({ ...now }) => now)
    } catch {
      // 기준일이 바뀌었으면 곧 새 차트로 바뀌므로 알리지 않는다
      const isCurrent = client.getQueryData(stockQuery(code).queryKey)?.asOf === asOf
      if (mounted.current && isCurrent) showToast('데이터를 불러오지 못했습니다.')
    } finally {
      loading.current = false
      wanted.current = null
    }
  }

  const pick = (months: number) => {
    setView(periodView(months))
    wanted.current = older.from && isLonger(months, older.from) ? months : null
    if (wanted.current !== null) loadOlder()
  }

  return (
    <>
      <div className="box">
        <StockChart
          candles={candles}
          from={older.from}
          view={view}
          onReachStart={() => void loadOlder()}
          settings={settings}
          onResize={(size) => saveChartSettings({ ...settings, size })}
        />
      </div>
      <div className="range" role="group" aria-label="조회 기간">
        {PERIODS.map(([months, label]) => (
          <button key={months} type="button" aria-pressed={months === view.months} onClick={() => pick(months)}>
            {label}
          </button>
        ))}
      </div>
    </>
  )
}
