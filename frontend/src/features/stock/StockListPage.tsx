import { useQuery } from '@tanstack/react-query'
import { useState } from 'react'
import { stocksQuery } from '../../shared/api/queries.ts'
import { DatePicker } from '../../shared/date/DatePicker.tsx'
import { PastNotice } from '../../shared/date/PastNotice.tsx'
import { useAsOf } from '../../shared/date/useAsOf.ts'
import { count } from '../../shared/format.ts'
import { useMarket } from '../../shared/market.ts'
import { MarketFilter } from '../../shared/MarketFilter.tsx'
import { Pages } from '../../shared/Pages.tsx'
import { LoadError, Loading } from '../../shared/RequestStatus.tsx'
import type { Sort } from '../../shared/sortStocks.ts'
import { StockTable } from '../../shared/StockTable.tsx'

export function StockListPage() {
  const { date, ready, dayWord } = useAsOf()
  const [market] = useMarket()
  const [newHigh, setNewHigh] = useState(false)
  const [sort, setSort] = useState<Sort>({ key: 'rs', dir: 'desc' })
  const [page, setPage] = useState(1)

  // 요청을 보내기 전에 되돌려, 새 조건의 2쪽을 잠깐이라도 부르지 않는다
  const condition = [date, market, newHigh, sort.key, sort.dir].join()
  const [seenCondition, setSeenCondition] = useState(condition)
  if (condition !== seenCondition) {
    setSeenCondition(condition)
    setPage(1)
  }

  const { data, isError, refetch } = useQuery({
    ...stocksQuery({ market, newHigh: newHigh || undefined, sort: sort.key, dir: sort.dir, page, date }),
    enabled: ready,
    // 정렬과 쪽만 바꿨을 때 이전 표를 남긴다. 표가 사라지면 열 제목에 있던 초점을 잃는다
    placeholderData: (previous, query) => {
      const before = query?.queryKey[1] as Parameters<typeof stocksQuery>[0] | undefined
      return before?.date === date && before?.market === market && !!before?.newHigh === newHigh ? previous : undefined
    },
  })

  const goToPage = (next: number) => {
    setPage(next)
    window.scrollTo(0, 0)
    // 마지막 쪽에서는 "다음"이 비활성이 되어 초점을 잃는다
    document.querySelector('main')?.focus({ preventScroll: true })
  }

  return (
    <>
      <div className="head">
        <h1>종목</h1>
        <DatePicker />
      </div>
      <PastNotice asOf={data?.asOf} />
      <div className="bar">
        <MarketFilter />
        <label>
          <input type="checkbox" checked={newHigh} onChange={(event) => setNewHigh(event.target.checked)} /> 52주 신고가만
          보기
        </label>
        <span className="dim end">{data && `${count(data.data.totalCount)}종목`}</span>
      </div>
      {data ? (
        <>
          <StockTable
            stocks={data.data.stocks}
            sort={sort}
            onSort={setSort}
            sector={false}
            empty={`${dayWord} 52주 신고가를 넘은 종목이 없습니다. 시장을 전체로 바꿔 보세요.`}
          />
          <Pages page={page} totalPages={data.data.totalPages} onPage={goToPage} />
        </>
      ) : isError ? (
        <LoadError onRetry={refetch} />
      ) : (
        <Loading />
      )}
    </>
  )
}
