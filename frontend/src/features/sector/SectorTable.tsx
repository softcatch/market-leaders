import type { CSSProperties, ReactNode } from 'react'
import { Link } from 'react-router'
import type { MarketFilter, SectorListItem } from '../../shared/api/types.ts'
import { useDateLink } from '../../shared/date/useAsOf.ts'
import { useListParams } from '../../shared/listParams.ts'
import { MarketBadge } from '../../shared/MarketBadge.tsx'
import { marketName } from './marketName.ts'
import { RankChange, Rate } from './parts.tsx'

const SORT_KEYS = ['rank', 'name', 'topStock', 'changeRate', 'rs', 'rankChange', 'newHigh'] as const
type SortKey = (typeof SORT_KEYS)[number]
type SectorSort = { key: SortKey; dir: 'asc' | 'desc' }

const firstDir = (key: SortKey) => (['rank', 'name', 'topStock'].includes(key) ? 'asc' : 'desc')

const newHighRate = (s: SectorListItem) => (s.newHighCount / s.stockCount) * 100
const valueOf = (s: SectorListItem, key: SortKey) =>
  key === 'topStock' ? s.topStock.name : key === 'newHigh' ? newHighRate(s) : s[key]

// 순위가 없는 산업군은 정렬과 관계없이 받은 순서로 맨 뒤에 둔다. 값이 같으면 그룹 RS가 높은 순이다
const sorted = (sectors: SectorListItem[], { key, dir }: SectorSort) => [
  ...sectors
    .filter(({ rank }) => rank !== null)
    .sort((x, y) => {
      const a = valueOf(x, key)
      const b = valueOf(y, key)
      const byRs = (y.rs ?? 0) - (x.rs ?? 0)
      if (a === null || b === null) return Number(a === null) - Number(b === null) || byRs
      const order = typeof a === 'string' ? a.localeCompare(String(b), 'ko') : a - Number(b)
      return (dir === 'asc' ? order : -order) || byRs
    }),
  ...sectors.filter(({ rank }) => rank === null),
]

type Props = {
  sectors: SectorListItem[]
  market: MarketFilter
  period: string
}

export function SectorTable({ sectors, market, period }: Props) {
  const { sortOf, setSort } = useListParams()
  const sort = sortOf(SORT_KEYS)
  const withDate = useDateLink()
  if (sectors.length === 0)
    return <div className="none">이 시장에는 해당하는 산업군이 없습니다. 시장을 전체로 바꿔 보세요.</div>

  const unranked = sectors.filter(({ rank }) => rank === null)

  const header = (key: SortKey, label: ReactNode, className?: string) => {
    const active = key === sort.key
    const next = active ? (sort.dir === 'asc' ? 'desc' : 'asc') : firstDir(key)
    return (
      <th className={className} aria-sort={active ? (sort.dir === 'asc' ? 'ascending' : 'descending') : undefined}>
        <button type="button" onClick={() => setSort({ key, dir: next })}>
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
      <table>
        <thead>
          <tr>
            {header('rank', '순위', 'rk')}
            {header('name', '산업군', 'l')}
            {header('topStock', '대표 종목', 'l c-rep')}
            {header('changeRate', '등락률')}
            {header('rs', '그룹 RS')}
            {header(
              'rankChange',
              <>
                <span className="sr">{period} 전 대비 </span>순위 변화
              </>,
            )}
            {header('newHigh', '신고가 비율', 'c-nh')}
          </tr>
        </thead>
        <tbody>
          {sorted(sectors, sort).map((s) => {
            const topStock = s.topStock.isDelisted ? (
              <span className="endn">{s.topStock.name}</span>
            ) : (
              <Link to={withDate(`/stocks/${s.topStock.code}`)}>{s.topStock.name}</Link>
            )
            return (
              <tr key={s.id} className={s.rank === null ? 'off' : undefined}>
                <td className="rk">{s.rank ?? '-'}</td>
                <td className="l sec">
                  <Link to={withDate(`/sectors/${s.id}`)}>{s.name}</Link>
                  <span className="cnt">
                    {s.stockCount}종목
                    {market === 'ALL' && (
                      <span>
                        {' '}
                        (코스피 {s.kospiCount}, 코스닥 {s.stockCount - s.kospiCount})
                      </span>
                    )}
                  </span>
                  <span className="sub">대표 {topStock}</span>
                </td>
                <td className="l c-rep">
                  {topStock} <MarketBadge market={s.topStock.market} />
                </td>
                <td>
                  <Rate value={s.changeRate} />
                </td>
                <td>
                  {s.rs === null ? (
                    '-'
                  ) : (
                    <span className="g">
                      <i style={{ '--w': `${s.rs}%` } as CSSProperties} />
                      <b>{s.rs}</b>
                    </span>
                  )}
                </td>
                <td className={s.rankChange === 0 ? 'dim' : undefined}>
                  <RankChange value={s.rankChange} />
                </td>
                <td className="c-nh r">
                  {newHighRate(s).toFixed(0)}%
                  <small>
                    {s.stockCount}개 중 {s.newHighCount}개
                  </small>
                </td>
              </tr>
            )
          })}
        </tbody>
      </table>
      {unranked.length > 0 && (
        <p className="dim">
          {market !== 'ALL' && `${marketName(market)} `}종목이 3개 미만인 산업군은 그룹 RS와 순위를 매기지 않습니다.
          {unranked.some(({ stockCount }) => stockCount >= 3) &&
            ' 거래일이 부족한 산업군도 그룹 RS와 순위를 매기지 않습니다.'}
        </p>
      )}
    </>
  )
}
