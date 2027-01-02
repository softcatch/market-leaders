import { Link } from 'react-router'
import type { LeaderStock } from '../../shared/api/types.ts'
import { useDateLink } from '../../shared/date/useAsOf.ts'
import { Delisted } from '../../shared/Delisted.tsx'
import { count, rate } from '../../shared/format.ts'
import { useListParams } from '../../shared/listParams.ts'
import { MarketBadge } from '../../shared/MarketBadge.tsx'
import { SortMenu } from '../../shared/SortMenu.tsx'
import { firstDir, reverse, type SortOf } from '../../shared/sortStocks.ts'
import { StarButton } from '../../shared/StarButton.tsx'
import { StockMark } from '../../shared/StockMark.tsx'

type SortKey = 'name' | 'sector' | 'closePrice' | 'changeRate' | 'rs' | 'highGapPct' | 'volumeRatio'
type LeaderSort = SortOf<SortKey>

const COLUMNS: [SortKey, string, string][] = [
  ['name', '종목', 'l'],
  ['sector', '산업군', 'l c-sec'],
  ['closePrice', '현재가', 'c-px'],
  ['changeRate', '등락률', 'c-ch'],
  ['rs', 'RS', 'm'],
  ['highGapPct', '신고가까지', 'm c-gap'],
  ['volumeRatio', '평균 대비 거래량', 'm c-vol'],
]
const MENU: [SortKey, string][] = [
  ['rs', 'RS'],
  ['changeRate', '등락률'],
  ['highGapPct', '신고가까지'],
  ['volumeRatio', '평균 대비 거래량'],
  ['closePrice', '현재가'],
  ['name', '이름'],
]
const SORT_KEYS = COLUMNS.map(([key]) => key)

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

  // 휴대폰에서는 이 가운데 하나만 보인다
  const shownMetric = sort.key === 'highGapPct' || sort.key === 'volumeRatio' ? sort.key : 'rs'
  const on = (key: SortKey) => (key === shownMetric ? ' on' : '')

  return (
    <>
      <SortMenu sort={sort} options={MENU} onSort={setSort} />
      <table>
        <thead>
          <tr>
            <th className="st">
              <span className="sr">관심</span>
            </th>
            {COLUMNS.map(([key, label, className]) => {
              const active = key === sort.key
              return (
                <th
                  key={key}
                  className={`${className}${on(key)}`}
                  aria-sort={active ? (sort.dir === 'asc' ? 'ascending' : 'descending') : undefined}
                >
                  <button type="button" onClick={() => setSort(active ? reverse(sort) : { key, dir: firstDir(key) })}>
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
            const color = change[0] === '+' ? 'up' : change[0] === '−' ? 'down' : 'dim'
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
                <td className="c-px">
                  {count(s.closePrice)}
                  <span className="sub">
                    <span className={color}>{change}</span>
                  </span>
                </td>
                <td className={`c-ch ${color}`}>{change}</td>
                <td className={`m rs${on('rs')}`}>{s.rs}</td>
                <td className={`m c-gap${on('highGapPct')}`}>
                  <div className="rail">
                    {near && s.low52w !== null && (
                      <span className="track" title="왼쪽 끝은 52주 최저가, 오른쪽 끝은 최고가">
                        <i style={{ left: `${position(s, s.low52w)}%` }} />
                      </span>
                    )}
                    <b>{s.highGapPct.toFixed(1)}%</b>
                  </div>
                </td>
                <td className={`m c-vol${on('volumeRatio')}${s.volumeRatio !== null && s.volumeRatio >= 2 ? ' hot' : ''}`}>
                  {s.volumeRatio === null ? '-' : `${s.volumeRatio.toFixed(1)}배`}
                </td>
              </tr>
            )
          })}
        </tbody>
      </table>
    </>
  )
}
