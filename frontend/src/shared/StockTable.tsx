import type { ReactNode } from 'react'
import { Link } from 'react-router'
import type { StockListItem, StockSort } from './api/types.ts'
import { useDateLink } from './date/useAsOf.ts'
import { Delisted } from './Delisted.tsx'
import { count, rate, won } from './format.ts'
import { MarketBadge } from './MarketBadge.tsx'
import { moveFocusToMain } from './moveFocusToMain.ts'
import { NewListing } from './NewListing.tsx'
import { SortMenu } from './SortMenu.tsx'
import { firstDir, reverse, type Sort } from './sortStocks.ts'
import { StarButton } from './StarButton.tsx'
import { StockMark } from './StockMark.tsx'
import './table.css'

type Props = {
  stocks: StockListItem[]
  sort: Sort
  onSort: (sort: Sort) => void
  empty: ReactNode
  sector?: boolean
  onRemoved?: (code: string) => void
}

// 휴대폰에서는 이 열 가운데 하나만 보인다
const METRICS: [StockSort, string, (stock: StockListItem) => ReactNode][] = [
  ['rs', 'RS', (s) => s.rs ?? '-'],
  ['tradingValue', '거래대금', (s) => won(s.tradingValue)],
  ['volume', '거래량', (s) => count(s.volume)],
  ['volumeRatio', '평균 대비 거래량', (s) => (s.volumeRatio === null ? '-' : `${s.volumeRatio.toFixed(1)}배`)],
  ['marketCap', '시가총액', (s) => won(s.marketCap)],
]
const [RS, ...REST] = METRICS.map(([key, label]) => [key, label] as const)
const MENU: (readonly [StockSort, string])[] = [
  RS,
  ['changeRate', '등락률'],
  ...REST,
  ['closePrice', '현재가'],
  ['name', '이름'],
]

function Rate({ value }: { value: number | null }) {
  const text = rate(value)
  return <span className={text[0] === '+' ? 'up' : text[0] === '−' ? 'down' : 'dim'}>{text}</span>
}

// 받은 순서 그대로 그린다. 정렬은 서버나 sortStocks가 한다
export function StockTable({ stocks, sort, onSort, empty, sector = true, onRemoved }: Props) {
  const withDate = useDateLink()
  if (stocks.length === 0) return <div className="none">{empty}</div>

  const shownMetric = METRICS.some(([key]) => key === sort.key) ? sort.key : 'rs'
  const metricClass = (key: StockSort) => `m ${key}${key === shownMetric ? ' on' : ''}`

  const header = (key: StockSort, label: string, className: string) => {
    const active = key === sort.key
    return (
      <th key={key} className={className} aria-sort={active ? (sort.dir === 'asc' ? 'ascending' : 'descending') : undefined}>
        <button type="button" onClick={() => onSort(active ? reverse(sort) : { key, dir: firstDir(key) })}>
          {label}
          <span className="a" aria-hidden="true">
            {active && (sort.dir === 'asc' ? '▴' : '▾')}
          </span>
        </button>
      </th>
    )
  }

  return (
    <>
      <SortMenu sort={sort} options={MENU} onSort={onSort} />
      <table className="stk" ref={moveFocusToMain}>
        <thead>
          <tr>
            <th className="st">
              <span className="sr">관심</span>
            </th>
            {header('name', '종목', 'l')}
            {sector && header('sector', '산업군', 'l c-sec')}
            {header('closePrice', '현재가', 'c-px')}
            {header('changeRate', '등락률', 'c-ch')}
            {METRICS.map(([key, label]) => header(key, label, metricClass(key)))}
          </tr>
        </thead>
        <tbody>
          {stocks.map((s) => (
            <tr key={s.code} className={s.isDelisted ? 'ended' : undefined}>
              <td className="st">{!s.isDelisted && <StarButton code={s.code} name={s.name} onRemoved={onRemoved} />}</td>
              <td className="l">
                <div className="nm">
                  <StockMark name={s.name} />
                  <div>
                    {s.isDelisted ? (
                      <span className="endn">{s.name}</span>
                    ) : (
                      <Link to={withDate(`/stocks/${s.code}`)}>{s.name}</Link>
                    )}{' '}
                    <MarketBadge market={s.market} /> {s.isNewHigh && <span className="nh">신고가</span>}{' '}
                    <NewListing rs={s.rs} />{' '}
                    <Delisted isDelisted={s.isDelisted} />
                    {sector && <span className="sub">{s.sector?.name ?? '미정'}</span>}
                  </div>
                </div>
              </td>
              {sector && (
                <td className="l c-sec">
                  {s.sector && !s.isDelisted ? (
                    <Link className="dim" to={withDate(`/sectors/${s.sector.id}`)}>
                      {s.sector.name}
                    </Link>
                  ) : (
                    (s.sector?.name ?? '미정')
                  )}
                </td>
              )}
              <td className="c-px">
                {count(s.closePrice)}
                <span className="sub">
                  <Rate value={s.changeRate} />
                </span>
              </td>
              <td className="c-ch">
                <Rate value={s.changeRate} />
              </td>
              {METRICS.map(([key, , show]) => (
                <td key={key} className={metricClass(key)}>
                  {show(s)}
                </td>
              ))}
            </tr>
          ))}
        </tbody>
      </table>
    </>
  )
}
