import { Link } from 'react-router'
import type { LeaderStock } from '../../shared/api/types.ts'
import { useDateLink } from '../../shared/date/useAsOf.ts'
import { Delisted } from '../../shared/Delisted.tsx'
import { count, rate } from '../../shared/format.ts'
import { useListParams } from '../../shared/listParams.ts'
import { MarketBadge } from '../../shared/MarketBadge.tsx'
import { StarButton } from '../../shared/StarButton.tsx'
import { StockMark } from '../../shared/StockMark.tsx'

type SortKey = 'name' | 'sector' | 'closePrice' | 'changeRate' | 'rs' | 'highGapPct' | 'volumeRatio'
type LeaderSort = { key: SortKey; dir: 'asc' | 'desc' }

const COLUMNS: [SortKey, string, string?][] = [
  ['name', '종목', 'l'],
  ['sector', '산업군', 'l c-sec'],
  ['closePrice', '현재가', 'c-px'],
  ['changeRate', '등락률'],
  ['rs', 'RS'],
  ['highGapPct', '신고가까지', 'c-gap'],
  ['volumeRatio', '평균 대비 거래량', 'c-vol'],
]
const SORT_KEYS = COLUMNS.map(([key]) => key)
const firstDir = (key: SortKey) => (['name', 'sector', 'highGapPct'].includes(key) ? 'asc' : 'desc')

const valueOf = (stock: LeaderStock, key: SortKey) => (key === 'sector' ? (stock.sector?.name ?? null) : stock[key])

// 값이 없으면 방향과 관계없이 맨 뒤다. RS까지 같으면 서버가 준 순서(시가총액, 종목코드)가 남는다
const sorted = (stocks: LeaderStock[], { key, dir }: LeaderSort) =>
  stocks.toSorted((x, y) => {
    const a = valueOf(x, key)
    const b = valueOf(y, key)
    if (a === null || b === null) return Number(a === null) - Number(b === null) || y.rs - x.rs
    const order = typeof a === 'string' ? a.localeCompare(String(b), 'ko') : a - Number(b)
    return (dir === 'asc' ? order : -order) || y.rs - x.rs
  })

// 52주 최저가와 최고가 사이에서 종가의 위치(%). 점이 왼쪽 끝을 벗어나지 않게 6부터 둔다
function position({ closePrice, highGapPct }: LeaderStock, low52w: number) {
  const high = closePrice / (1 - highGapPct / 100)
  return high > low52w ? Math.max(6, ((closePrice - low52w) / (high - low52w)) * 100) : 100
}

type Props = { stocks: LeaderStock[]; near: boolean }

export function LeadersTable({ stocks, near }: Props) {
  const { sortOf, setSort } = useListParams()
  const sort = sortOf(SORT_KEYS)
  const withDate = useDateLink()
  if (stocks.length === 0)
    return <div className="none">조건에 맞는 종목이 없습니다. 거리를 늘리거나 시장을 전체로 바꿔 보세요.</div>

  return (
    <table>
      <thead>
        <tr>
          <th className="st">
            <span className="sr">관심</span>
          </th>
          {COLUMNS.map(([key, label, className]) => {
            const active = key === sort.key
            const next = active ? (sort.dir === 'asc' ? 'desc' : 'asc') : firstDir(key)
            return (
              <th
                key={key}
                className={className}
                aria-sort={active ? (sort.dir === 'asc' ? 'ascending' : 'descending') : undefined}
              >
                <button type="button" onClick={() => setSort({ key, dir: next })}>
                  {label}
                  <span className="a" aria-hidden="true">
                    {active && (sort.dir === 'asc' ? '▴' : '▾')}
                  </span>
                </button>
              </th>
            )
          })}
        </tr>
      </thead>
      <tbody>
        {sorted(stocks, sort).map((s) => {
          const change = rate(s.changeRate)
          const gap = `${s.highGapPct.toFixed(1)}%`
          return (
            <tr key={s.code} className={s.isDelisted ? 'ended' : undefined}>
              <td className="st">{!s.isDelisted && <StarButton code={s.code} name={s.name} />}</td>
              <td className="l">
                <div className="nm">
                  <StockMark name={s.name} />
                  <div>
                    {s.isDelisted ? (
                      <span className="endn">{s.name}</span>
                    ) : (
                      <Link to={withDate(`/stocks/${s.code}`)}>{s.name}</Link>
                    )}{' '}
                    <MarketBadge market={s.market} /> <Delisted isDelisted={s.isDelisted} />
                    <span className="sub">{s.sector?.name ?? '미정'}</span>
                  </div>
                </div>
              </td>
              <td className="l c-sec">
                {s.sector && !s.isDelisted ? (
                  <Link className="dim" to={withDate(`/sectors/${s.sector.id}`)}>
                    {s.sector.name}
                  </Link>
                ) : (
                  (s.sector?.name ?? '미정')
                )}
              </td>
              <td className="c-px">{count(s.closePrice)}</td>
              <td className={change[0] === '+' ? 'up' : change[0] === '−' ? 'down' : 'dim'}>{change}</td>
              <td className="rs">{s.rs}</td>
              <td className="c-gap">
                <div className="rail">
                  {near && s.low52w !== null && (
                    <span className="track" title="왼쪽 끝은 52주 최저가, 오른쪽 끝은 최고가">
                      <i style={{ left: `${position(s, s.low52w)}%` }} />
                    </span>
                  )}
                  <b>{gap}</b>
                </div>
              </td>
              <td className={s.volumeRatio !== null && s.volumeRatio >= 2 ? 'c-vol hot' : 'c-vol'}>
                {s.volumeRatio === null ? '-' : `${s.volumeRatio.toFixed(1)}배`}
                <span className="sub">신고가까지 {gap}</span>
              </td>
            </tr>
          )
        })}
      </tbody>
    </table>
  )
}
