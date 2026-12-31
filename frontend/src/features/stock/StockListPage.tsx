import { useQuery } from '@tanstack/react-query'
import { useEffect, useState } from 'react'
import { stocksQuery } from '../../shared/api/queries.ts'
import { DatePicker } from '../../shared/date/DatePicker.tsx'
import { PastNotice } from '../../shared/date/PastNotice.tsx'
import { useAsOf } from '../../shared/date/useAsOf.ts'
import { count } from '../../shared/format.ts'
import { useListParams } from '../../shared/listParams.ts'
import { useMarket } from '../../shared/market.ts'
import { MarketFilter } from '../../shared/MarketFilter.tsx'
import { Pages } from '../../shared/Pages.tsx'
import { LoadError, Loading } from '../../shared/RequestStatus.tsx'
import { STOCK_SORTS } from '../../shared/sortStocks.ts'
import { StockTable } from '../../shared/StockTable.tsx'

export function StockListPage() {
  const { date, ready, dayWord } = useAsOf()
  const [market] = useMarket()
  const { oneOf, sortOf, page: askedPage, set, setSort, clearPage } = useListParams()
  const newHigh = oneOf('newHigh', ['true', 'false'], 'false') === 'true'
  const sort = sortOf(STOCK_SORTS)

  // 시장은 주소에 없다. 바뀌면 주소에서 쪽 번호가 빠지기 전에도 1쪽으로 보아, 새 시장의 이전 쪽을 부르지 않는다
  const [seenMarket, setSeenMarket] = useState(market)
  const marketChanged = market !== seenMarket
  if (marketChanged && askedPage === 1) setSeenMarket(market)
  const page = marketChanged ? 1 : askedPage

  const { data, isError, isPlaceholderData, refetch } = useQuery({
    ...stocksQuery({ market, newHigh: newHigh || undefined, sort: sort.key, dir: sort.dir, page, date }),
    enabled: ready,
    // 정렬과 쪽만 바꿨을 때 이전 표를 남긴다. 표가 사라지면 열 제목에 있던 초점을 잃는다.
    // 마지막 쪽을 넘어 비어 있던 결과는 남기지 않는다
    placeholderData: (previous, query) => {
      const before = query?.queryKey[1] as Parameters<typeof stocksQuery>[0] | undefined
      const same = before?.date === date && before?.market === market && !!before?.newHigh === newHigh
      return same && previous?.data.stocks.length ? previous : undefined
    },
  })

  const beyondLast = page > 1 && !isPlaceholderData && data?.data.stocks.length === 0
  const dropPage = askedPage > 1 && (marketChanged || beyondLast)
  useEffect(() => {
    if (dropPage) clearPage()
  })

  const goToPage = (next: number) => {
    set({ page: next })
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
          <input
            type="checkbox"
            checked={newHigh}
            onChange={(event) => set({ newHigh: event.target.checked ? 'true' : undefined })}
          />{' '}
          52주 신고가만 보기
        </label>
        <span className="dim end">{data && `${count(data.data.totalCount)}종목`}</span>
      </div>
      {data && !beyondLast ? (
        <>
          <StockTable
            stocks={data.data.stocks}
            sort={sort}
            onSort={setSort}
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
