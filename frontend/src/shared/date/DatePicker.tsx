import { useQuery } from '@tanstack/react-query'
import { useState } from 'react'
import { useLocation } from 'react-router'
import { tradingDatesQuery } from '../api/queries.ts'
import { showToast } from '../toast.ts'
import { isDate, useAsOf, useSetDate } from './useAsOf.ts'

const dotted = (date: string) => date.replaceAll('-', '.')

// 구분 기호 없이 쓰면 8자리만 받는다. 2025031처럼 여러 날짜로 읽히는 값을 짐작하지 않기 위해서다
const parse = (text: string) => {
  const match = /^(\d{4})(?:(\d{2})(\d{2})|[.\-/ ]+(\d{1,2})[.\-/ ]+(\d{1,2}))$/.exec(text.trim())
  if (!match) return undefined
  const [, year, month = match[4], day = match[5]] = match
  const date = `${year}-${month.padStart(2, '0')}-${day.padStart(2, '0')}`
  return isDate(date) ? date : undefined
}

export function DatePicker() {
  const { date } = useAsOf()
  const setDate = useSetDate()
  const { data } = useQuery(tradingDatesQuery())
  const dates = data?.data.dates ?? []
  const last = dates.at(-1)
  // 휴장일이면 앞 거래일이다
  const shown = date ? (dates.findLast((day) => day <= date) ?? date) : last
  const index = dates.findIndex((day) => day === shown)

  // 치는 중인 값. Enter를 누르거나 칸을 떠나거나 주소가 바뀌면 비운다
  const [typed, setTyped] = useState<string>()
  const { key } = useLocation()
  const [seenKey, setSeenKey] = useState(key)
  if (key !== seenKey) {
    setSeenKey(key)
    setTyped(undefined)
  }

  const go = (day: string) => {
    const next = day === last ? undefined : day
    // 보이는 날짜나 주소의 날짜를 다시 골라도 뒤로 가기에 같은 화면이 쌓이지 않게 한다
    if (day !== shown && next !== date) setDate(next)
  }
  const inRange = (day: string) => last !== undefined && day >= dates[0] && day <= last
  const commit = () => {
    if (typed === undefined) return
    setTyped(undefined)
    const day = parse(typed)
    if (!day) showToast('날짜를 2026.12.24처럼 연, 월, 일 순서로 입력해 주세요.')
    else if (inRange(day)) go(day)
    else if (last) showToast(`${dotted(dates[0])}부터 ${dotted(last)}까지 고를 수 있습니다.`)
  }

  // iOS는 버튼을 눌러도 칸에 초점이 남으므로, 직접 떼어 친 날짜를 먼저 반영한다
  const leaveInput = () => (document.activeElement as HTMLElement | null)?.blur()

  return (
    <div className="day">
      <button
        type="button"
        aria-label="이전 거래일"
        disabled={index < 1}
        onMouseDown={leaveInput}
        onClick={() => go(dates[index - 1])}
      >
        ‹
      </button>
      <div className="date">
        <input
          inputMode="numeric"
          autoComplete="off"
          aria-label="기준 날짜, 연월일 순서"
          disabled={!last}
          value={typed ?? (shown ? dotted(shown) : '')}
          onChange={({ target }) => setTyped(target.value)}
          onFocus={({ target }) => target.select()}
          // 초점이 남은 칸을 다시 눌러 쳐도 보이던 날짜 사이에 끼어들지 않게 한다.
          // Chrome은 선택된 글자를 누르면 click 뒤에 선택을 풀므로 그다음에 선택한다
          onClick={({ currentTarget }) => typed === undefined && setTimeout(() => currentTarget.select())}
          onBlur={commit}
          onKeyDown={({ key: pressed, keyCode, nativeEvent, currentTarget }) => {
            // Safari는 한글 조합을 끝내는 키를 isComposing 없이 keyCode 229로 보낸다
            if (nativeEvent.isComposing || keyCode === 229) return
            if (pressed !== 'Enter') return
            commit()
            // 칸의 글자가 바뀌면 선택이 풀리므로 다시 그린 뒤에 선택한다
            setTimeout(() => currentTarget.select())
          }}
        />
        <i>
          <svg viewBox="0 0 20 20" aria-hidden="true">
            <path d="M3 5h14v12H3zM3 8.5h14M7 3v3.5M13 3v3.5" />
          </svg>
          {/* 아이콘 위에 투명하게 겹쳐, 누르면 브라우저 달력이 열린다 */}
          <input
            type="date"
            aria-label="달력에서 고르기"
            tabIndex={-1}
            min={dates[0]}
            max={last}
            disabled={!last}
            value={shown ?? ''}
            // 달력을 닫은 뒤 초점이 남은 채로 숫자를 치면 날짜가 바뀐다
            onKeyDown={(event) => /^\d$/.test(event.key) && !event.metaKey && !event.ctrlKey && event.preventDefault()}
            onChange={({ target }) => inRange(target.value) && go(target.value)}
          />
        </i>
      </div>
      <button
        type="button"
        aria-label="다음 거래일"
        disabled={index < 0 || shown === last}
        onMouseDown={leaveInput}
        onClick={() => go(dates[index + 1])}
      >
        ›
      </button>
      <span>종가 기준</span>
    </div>
  )
}
