import { useQuery } from '@tanstack/react-query'
import { sectorCategoriesQuery, sectorsQuery } from '../../shared/api/queries.ts'
import { DatePicker } from '../../shared/date/DatePicker.tsx'
import { PastNotice } from '../../shared/date/PastNotice.tsx'
import { useAsOf } from '../../shared/date/useAsOf.ts'
import { useListParams } from '../../shared/listParams.ts'
import { useMarket } from '../../shared/market.ts'
import { MarketFilter } from '../../shared/MarketFilter.tsx'
import { LoadError, Loading } from '../../shared/RequestStatus.tsx'
import { SectorTable } from './SectorTable.tsx'
import '../../shared/table.css'
import './sector.css'

const PERIODS = [
  ['1w', '1주'],
  ['1m', '1개월'],
  ['3m', '3개월'],
  ['6m', '6개월'],
] as const
const CHANGES = PERIODS.map(([value]) => value)

export function SectorListPage() {
  const { date, ready } = useAsOf()
  const [market] = useMarket()
  const { has, oneOf, set } = useListParams()
  const change = oneOf('change', CHANGES, '1m')
  const period = PERIODS.find(([value]) => value === change)![1]

  const categories = useQuery(sectorCategoriesQuery())
  // 받은 목록에 없는 번호는 전체로 본다
  const category = oneOf('categoryId', categories.data?.data.categories.map(({ id }) => String(id)) ?? [], '')
  const { data, isError, refetch } = useQuery({
    ...sectorsQuery({ market, categoryId: category ? Number(category) : undefined, change, date }),
    // 주소의 대분류가 목록에 있는지 확인한 뒤에 요청한다
    enabled: ready && (!has('categoryId') || categories.isFetched),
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
            value={category}
            onChange={({ target }) => set({ categoryId: target.value || undefined })}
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
            {PERIODS.map(([value, label]) => (
              <button key={value} type="button" aria-pressed={value === change} onClick={() => set({ change: value })}>
                {label}
              </button>
            ))}
          </div>
        </div>
      </div>
      {data ? (
        <SectorTable sectors={data.data.sectors} market={market} period={period} />
      ) : isError ? (
        <LoadError onRetry={refetch} />
      ) : (
        <Loading />
      )}
    </div>
  )
}
