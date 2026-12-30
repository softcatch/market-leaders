import { useQuery } from '@tanstack/react-query'
import { type KeyboardEvent, useEffect, useRef, useState } from 'react'
import { Link, useNavigate } from 'react-router'
import { stocksQuery } from '../../shared/api/queries.ts'
import type { StockListItem } from '../../shared/api/types.ts'
import { useDateLink } from '../../shared/date/useAsOf.ts'
import { MarketBadge } from '../../shared/MarketBadge.tsx'
import { SearchError } from '../../shared/RequestStatus.tsx'
import { StockMark } from '../../shared/StockMark.tsx'

// 돌려준 함수는 실패 상자가 DOM에서 빠지기 직전에 불린다. 그릴 때마다 불리지 않도록 컴포넌트 밖에 둔다.
// 이때는 React가 onFocus를 부르지 않아 사용자가 닫은 상자가 다시 열리지 않는다
const moveFocusToInput = (failure: HTMLDivElement) => () => {
  if (failure.contains(document.activeElement))
    failure.parentElement?.querySelector('input')?.focus({ preventScroll: true })
}

export function StockSearch() {
  const [text, setText] = useState('')
  const [open, setOpen] = useState(false)
  const [active, setActive] = useState(-1)
  const [previous, setPrevious] = useState<StockListItem[]>()
  const box = useRef<HTMLDivElement>(null)
  const input = useRef<HTMLInputElement>(null)
  const navigate = useNavigate()
  const withDate = useDateLink()

  // 한글을 조합하는 동안에는 maxLength를 넘겨 입력되고, 서버는 50자를 넘으면 거절한다
  const query = text.slice(0, 50)
  const { data, isSuccess, isFetchedAfterMount, errorUpdateCount, refetch } = useQuery({
    ...stocksQuery({ query }),
    enabled: query.trim() !== '',
  })
  // 다시 시도하면 상태가 error에서 pending으로 돌아가므로 isError 대신 이 검색어로 응답을 받은 적이 있는지 본다
  const failed = !isSuccess && isFetchedAfterMount
  // 다음 결과를 기다리는 동안 이전 목록을 보여준다. placeholderData는 실패한 뒤 다시 시도할 때 이전 목록을 되살려 쓰지 않는다
  const result = isSuccess ? data.data.stocks.slice(0, 8) : failed ? undefined : previous
  const stocks = result ?? []
  const shown = open && result !== undefined
  // 고른 뒤 결과가 줄어 그 항목이 없어지면 고르지 않은 것으로 본다
  const current = active < stocks.length ? active : -1

  useEffect(() => {
    const closeOutside = (event: PointerEvent) => {
      if (!box.current?.contains(event.target as Node)) setOpen(false)
    }
    document.addEventListener('pointerdown', closeOutside)
    return () => document.removeEventListener('pointerdown', closeOutside)
  }, [])

  const change = (value: string) => {
    setText(value)
    setPrevious(value.trim() === '' ? undefined : result)
    setActive(-1)
    setOpen(true)
  }

  const retry = () => {
    input.current?.focus() // 버튼이 사라져도 초점을 잃지 않게 한다
    void refetch()
  }

  const closeOnEscape = (event: KeyboardEvent) => {
    if (event.key === 'Escape') setOpen(false)
  }

  const onKeyDown = (event: KeyboardEvent) => {
    // Safari는 한글 조합을 끝내는 키를 isComposing 없이 keyCode 229로 보낸다
    if (event.nativeEvent.isComposing || event.keyCode === 229) return
    if (event.key === 'Escape') setOpen(false)
    // 이전 목록에서는 고르지 못한다
    if (!isSuccess || stocks.length === 0) return
    if (event.key === 'ArrowDown' || event.key === 'ArrowUp') {
      event.preventDefault()
      const next = event.key === 'ArrowDown' ? current + 1 : Math.max(current, 0) - 1
      setActive((next + stocks.length) % stocks.length)
      setOpen(true)
    } else if (event.key === 'Enter' && shown) {
      navigate(withDate(`/stocks/${encodeURIComponent(stocks[Math.max(current, 0)].code)}`))
      change('')
    }
  }

  return (
    <div className="find" ref={box}>
      <input
        ref={input}
        className="search"
        type="search"
        placeholder="종목명, 종목코드"
        aria-label="종목 검색"
        role="combobox"
        aria-expanded={shown}
        aria-controls="stock-hits"
        aria-activedescendant={shown && current >= 0 ? `stock-hit-${current}` : undefined}
        autoComplete="off"
        maxLength={50}
        value={text}
        onChange={(event) => change(event.target.value)}
        onFocus={() => setOpen(true)}
        onKeyDown={onKeyDown}
      />
      <div className="hits" id="stock-hits" role="listbox" hidden={!shown}>
        {stocks.map(({ code, name, market, sector }, i) => (
          <Link
            key={code}
            id={`stock-hit-${i}`}
            role="option"
            aria-selected={i === current}
            to={withDate(`/stocks/${encodeURIComponent(code)}`)}
            onClick={() => change('')}
          >
            <StockMark name={name} />
            <span>
              <b>{name}</b> <MarketBadge market={market} />
              <small>
                {code} {sector?.name ?? '미정'}
              </small>
            </span>
          </Link>
        ))}
        {result?.length === 0 && <p>찾는 종목이 없습니다. 종목명이나 종목코드를 확인해 주세요.</p>}
      </div>
      {open && failed && (
        <div className="hits" ref={moveFocusToInput} onKeyDown={closeOnEscape}>
          <SearchError onRetry={retry} errorCount={errorUpdateCount} />
        </div>
      )}
    </div>
  )
}
