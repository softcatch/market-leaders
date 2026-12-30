import type { ReactNode } from 'react'
import { Link } from 'react-router'
import type { StockListItem, StockSort } from './api/types.ts'
import { useDateLink } from './date/useAsOf.ts'
import { Delisted } from './Delisted.tsx'
import { count, rate, won } from './format.ts'
import { MarketBadge } from './MarketBadge.tsx'
import { NewListing } from './NewListing.tsx'
import type { Sort } from './sortStocks.ts'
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
// 메뉴에는 없고 열 제목으로만 고르는 기준. 이 기준으로 정렬 중일 때만 메뉴에 보인다
const HEADER_ONLY: (readonly [StockSort, string])[] = [
  ['market', '시장'],
  ['sector', '산업군'],
]

const isText = (key: StockSort) => ['name', 'market', 'sector'].includes(key)
const firstDir = (key: StockSort): Sort['dir'] => (isText(key) ? 'asc' : 'desc')
const reverse = ({ key, dir }: Sort): Sort => ({ key, dir: dir === 'asc' ? 'desc' : 'asc' })

function Rate({ value }: { value: number | null }) {
  const text = rate(value)
  return <span className={text[0] === '+' ? 'up' : text[0] === '−' ? 'down' : 'dim'}>{text}</span>
}

// 돌려준 함수는 상자가 DOM에서 빠지기 직전에 불린다. 그릴 때마다 불리지 않도록 컴포넌트 밖에 둔다
const moveFocusToMain = (box: HTMLElement | null) => () => {
  if (box?.contains(document.activeElement)) document.querySelector('main')?.focus({ preventScroll: true })
}

// 받은 순서 그대로 그린다. 정렬은 서버나 sortStocks가 한다
export function StockTable({ stocks, sort, onSort, empty, sector = true, onRemoved }: Props) {
  const withDate = useDateLink()
  if (stocks.length === 0) return <div className="none">{empty}</div>

  const shownMetric = METRICS.some(([key]) => key === sort.key) ? sort.key : 'rs'
  const metricClass = (key: StockSort) => `m ${key}${key === shownMetric ? ' on' : ''}`
  const directions = isText(sort.key) ? ['가나다순', '가나다 역순'] : ['낮은 순', '높은 순']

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
      <div className="msort" ref={moveFocusToMain}>
        <label>
          정렬{' '}
          <select
            value={sort.key}
            onChange={(e) => {
              const key = e.target.value as StockSort
              onSort({ key, dir: firstDir(key) })
            }}
          >
            {[...MENU, ...HEADER_ONLY.filter(([key]) => key === sort.key)].map(([key, label]) => (
              <option key={key} value={key}>
                {label}
              </option>
            ))}
          </select>
        </label>
        <button type="button" onClick={() => onSort(reverse(sort))}>
          {directions[sort.dir === 'asc' ? 0 : 1]}
        </button>
      </div>
      <table className="stk" ref={moveFocusToMain}>
        <thead>
          <tr>
            <th className="st">
              <span className="sr">관심</span>
            </th>
            {header('name', '종목', 'l')}
            {header('market', '시장', 'l c-mk')}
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
                    {s.isNewHigh && <span className="nh">신고가</span>} <NewListing rs={s.rs} />{' '}
                    <Delisted isDelisted={s.isDelisted} />
                    <span className="sub">
                      <MarketBadge market={s.market} /> {sector && (s.sector?.name ?? '미정')}
                    </span>
                  </div>
                </div>
              </td>
              <td className="l c-mk">
                <MarketBadge market={s.market} />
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
