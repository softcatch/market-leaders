import { useQuery } from '@tanstack/react-query'
import { useState } from 'react'
import { sectorCategoriesQuery, sectorsQuery } from '../../shared/api/queries.ts'
import { DatePicker } from '../../shared/date/DatePicker.tsx'
import { PastNotice } from '../../shared/date/PastNotice.tsx'
import { useAsOf } from '../../shared/date/useAsOf.ts'
import { useMarket } from '../../shared/market.ts'
import { MarketFilter } from '../../shared/MarketFilter.tsx'
import { LoadError, Loading } from '../../shared/RequestStatus.tsx'
import { type SectorSort, SectorTable } from './SectorTable.tsx'
import '../../shared/table.css'
import './sector.css'

const PERIODS = [
  ['1w', '1주'],
  ['1m', '1개월'],
  ['3m', '3개월'],
  ['6m', '6개월'],
] as const

export function SectorListPage() {
  const { date, ready } = useAsOf()
  const [market] = useMarket()
  const [categoryId, setCategoryId] = useState<number>()
  const [[change, period], setPeriod] = useState<(typeof PERIODS)[number]>(PERIODS[1])
  const [sort, setSort] = useState<SectorSort>({ key: 'rs', dir: 'desc' })

  const categories = useQuery(sectorCategoriesQuery())
  const { data, isError, refetch } = useQuery({
    ...sectorsQuery({ market, categoryId, change, date }),
    enabled: ready,
  })

  return (
    <div className="sectors">
      <div className="head">
        <h1>산업군</h1>
        <DatePicker />
      </div>
      <PastNotice asOf={data?.asOf} />
      <div className="bar">
        <MarketFilter />
        <label>
          대분류{' '}
          <select
            value={categoryId ?? ''}
            onChange={({ target }) => setCategoryId(target.value ? Number(target.value) : undefined)}
          >
            <option value="">전체</option>
            {categories.data?.data.categories.map(({ id, name }) => (
              <option key={id} value={id}>
                {name}
              </option>
            ))}
          </select>
        </label>
        {/* label로 감싸면 글자를 눌렀을 때 첫 버튼이 눌린다 */}
        <div className="end period">
          순위 변화
          <div className="seg" role="group" aria-label="순위 변화 기간">
            {PERIODS.map((option) => (
              <button key={option[0]} type="button" aria-pressed={option[0] === change} onClick={() => setPeriod(option)}>
                {option[1]}
              </button>
            ))}
          </div>
        </div>
      </div>
      {data ? (
        <SectorTable sectors={data.data.sectors} market={market} period={period} sort={sort} onSort={setSort} />
      ) : isError ? (
        <LoadError onRetry={refetch} />
      ) : (
        <Loading />
      )}
    </div>
  )
}
