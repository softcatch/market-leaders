import { useQuery } from '@tanstack/react-query'
import { useState } from 'react'
import { leadersQuery } from '../../shared/api/queries.ts'
import { DatePicker } from '../../shared/date/DatePicker.tsx'
import { PastNotice } from '../../shared/date/PastNotice.tsx'
import { useAsOf } from '../../shared/date/useAsOf.ts'
import { useListParams } from '../../shared/listParams.ts'
import { useMarket } from '../../shared/market.ts'
import { MarketFilter } from '../../shared/MarketFilter.tsx'
import { LoadError, Loading } from '../../shared/RequestStatus.tsx'
import { save, useSaved } from '../../shared/storage.ts'
import { LeadersTable } from './LeadersTable.tsx'
import '../../shared/table.css'
import './leaders.css'

const NEAR = 'ml.near'
const toNear = (saved: unknown) =>
  typeof saved === 'number' && Number.isInteger(saved) && saved >= 0 && saved <= 100 ? saved : 5

const TABS = [
  ['breakout', '돌파'],
  ['near', '근접'],
] as const
const TAB_VALUES = TABS.map(([value]) => value)

export function LeadersPage() {
  const { date, ready, dayWord } = useAsOf()
  const [market] = useMarket()
  const { oneOf, set } = useListParams()
  const tab = oneOf('tab', TAB_VALUES, 'breakout')
  const maxGap = useSaved(NEAR, toNear)
  // 숫자를 지우고 새로 치는 동안에는 0을 채우지 않고 빈칸으로 둔다
  const [blank, setBlank] = useState(false)

  const { data, isError, isPlaceholderData, refetch } = useQuery({
    ...leadersQuery({ market, tab, maxGap, date }),
    enabled: ready,
    // 막대를 움직이는 동안 이전 표를 남긴다. 탭을 바꾸면 종목 수만 남긴다
    placeholderData: (previous, query) => {
      const before = query?.queryKey[1] as Parameters<typeof leadersQuery>[0] | undefined
      if (!previous || before?.date !== date || before?.market !== market) return undefined
      return before?.tab === tab ? previous : { ...previous, data: { ...previous.data, stocks: [] } }
    },
  })
  const stocks = data?.data.stocks ?? []
  const waiting = !data || (isPlaceholderData && stocks.length === 0)

  const changeNear = (value: string) => {
    setBlank(value === '')
    save(NEAR, Math.min(100, Math.max(0, Math.round(Number(value)))))
  }

  return (
    <div className="leaders">
      <div className="head">
        <h1>주도주 보드</h1>
        <DatePicker />
      </div>
      <PastNotice asOf={data?.asOf} />
      <div className="tabs" role="tablist">
        {TABS.map(([value, label]) => (
          <button key={value} type="button" role="tab" aria-selected={value === tab} onClick={() => set({ tab: value })}>
            {label} <span>{data?.data.counts[value]}</span>
          </button>
        ))}
      </div>
      <div className="bar">
        <MarketFilter />
        {tab === 'breakout' ? (
          <span className="dim">{`RS 80 이상이고 ${dayWord} 52주 신고가를 넘은 종목`}</span>
        ) : (
          <div className="near">
            <label htmlFor="near-range">신고가까지</label>
            <input
              type="range"
              id="near-range"
              min={0}
              max={100}
              value={maxGap}
              onChange={(event) => changeNear(event.target.value)}
            />
            <input
              type="number"
              min={0}
              max={100}
              aria-label="신고가까지 남은 거리"
              value={blank ? '' : maxGap}
              onChange={(event) => changeNear(event.target.value)}
              onBlur={() => setBlank(false)}
            />
            <span>% 이내</span>
          </div>
        )}
      </div>
      <div aria-live="polite">
        {!waiting ? (
          <LeadersTable stocks={stocks} near={tab === 'near'} />
        ) : isError ? (
          <LoadError onRetry={refetch} />
        ) : (
          <Loading />
        )}
      </div>
    </div>
  )
}
