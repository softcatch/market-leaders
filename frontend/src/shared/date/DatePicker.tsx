import { useQuery } from '@tanstack/react-query'
import { type ChangeEvent, useState } from 'react'
import { useLocation, useNavigationType } from 'react-router'
import { tradingDatesQuery } from '../api/queries.ts'
import { useAsOf, useSetDate } from './useAsOf.ts'

export function DatePicker() {
  const { date } = useAsOf()
  const setDate = useSetDate()
  const { data } = useQuery(tradingDatesQuery())
  const dates = data?.data.dates ?? []
  const last = dates.at(-1)
  // 휴장일이면 앞 거래일이다
  const shown = date ? (dates.findLast((day) => day <= date) ?? date) : last
  const index = dates.findIndex((day) => day === shown)

  // 치는 도중에 값을 바꾸면 입력이 끊기므로, 입력칸을 떠날 때까지 친 값을 그대로 보여준다
  const [typed, setTyped] = useState<string>()
  const { key } = useLocation()
  const navigationType = useNavigationType()
  const [seenKey, setSeenKey] = useState(key)
  if (key !== seenKey) {
    setSeenKey(key)
    // 입력칸에 있는 채로 뒤로 가면 주소의 날짜를 보여준다
    if (navigationType === 'POP') setTyped(undefined)
  }

  const go = (day: string) => {
    const next = day === last ? undefined : day
    // 같은 날짜를 다시 쳐도 뒤로 가기에 같은 화면이 쌓이지 않게 한다
    if (next !== date) setDate(next)
  }
  const change = ({ target }: ChangeEvent<HTMLInputElement>) => {
    const { value } = target
    // 연도를 치는 동안에는 범위 밖의 날짜가 잠깐 들어온다. 그때는 바꾸지 않는다
    const inRange = last !== undefined && value >= dates[0] && value <= last
    setTyped(inRange && document.activeElement !== target ? undefined : value)
    if (inRange) go(value)
  }

  return (
    <div className="day">
      <button type="button" aria-label="이전 거래일" disabled={index < 1} onClick={() => go(dates[index - 1])}>
        ‹
      </button>
      <input
        type="date"
        aria-label="기준 날짜"
        min={dates[0]}
        max={last}
        disabled={!last}
        value={typed ?? shown ?? ''}
        onChange={change}
        onBlur={() => setTyped(undefined)}
      />
      <button
        type="button"
        aria-label="다음 거래일"
        disabled={index < 0 || shown === last}
        onClick={() => go(dates[index + 1])}
      >
        ›
      </button>
      <span>종가 기준</span>
    </div>
  )
}
