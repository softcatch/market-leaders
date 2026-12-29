import { useQuery } from '@tanstack/react-query'
import { type MouseEvent, useState } from 'react'
import { Link } from 'react-router'
import { stocksQuery } from '../../shared/api/queries.ts'
import { DatePicker } from '../../shared/date/DatePicker.tsx'
import { PastNotice } from '../../shared/date/PastNotice.tsx'
import { useAsOf, useDateLink } from '../../shared/date/useAsOf.ts'
import { addFavorite, FAV_MAX, removeFavorite, useFavorites } from '../../shared/favorites.ts'
import { useMarket } from '../../shared/market.ts'
import { MarketFilter } from '../../shared/MarketFilter.tsx'
import { LoadError, Loading } from '../../shared/RequestStatus.tsx'
import { type Sort, sortStocks } from '../../shared/sortStocks.ts'
import { StockTable } from '../../shared/StockTable.tsx'
import { showToast } from '../../shared/toast.ts'
import './watchlist.css'

const focusMain = () => document.querySelector('main')?.focus({ preventScroll: true })

// 목록 전체를 되돌리면 그 사이 다른 탭에서 바꾼 것이 사라지므로 뺀 종목만 다시 담는다
const restore = (removed: string[]) => {
  if (removed.map((code) => addFavorite(code)).includes('full'))
    showToast(`관심 종목은 ${FAV_MAX}개까지 담을 수 있습니다.`)
}

export function WatchlistPage() {
  const { date, ready } = useAsOf()
  const withDate = useDateLink()
  const [market] = useMarket()
  const [sort, setSort] = useState<Sort>({ key: 'rs', dir: 'desc' })
  const favorites = useFavorites()
  const codes = favorites.slice(0, FAV_MAX)

  const { data, isError, isPlaceholderData, refetch } = useQuery({
    ...stocksQuery({ codes, date }),
    enabled: ready && codes.length > 0,
    // 종목을 빼거나 담았을 때만 이전 목록을 남긴다
    placeholderData: (previous, query) => {
      const before = query?.queryKey[1] as Parameters<typeof stocksQuery>[0] | undefined
      return before?.date === date ? previous : undefined
    },
  })

  const stocks = data?.data.stocks.filter(({ code }) => favorites.includes(code)) ?? []
  const shown = stocks.filter((stock) => market === 'ALL' || stock.market === market)
  // 이전 목록에는 방금 담은 종목이 없으므로 세지 않는다
  const missing =
    data && !isPlaceholderData ? codes.filter((code) => !stocks.some((stock) => stock.code === code)) : []
  const waiting = codes.length > 0 && (!data || (isPlaceholderData && stocks.length === 0))

  const onRemoved = (code: string) => {
    const name = stocks.find((stock) => stock.code === code)?.name
    // 줄과 함께 별이 사라진다
    if (document.activeElement?.getAttribute('aria-label') === `${name} 관심 종목`) focusMain()
    showToast(`관심 종목에서 뺐습니다: ${name}`, () => restore([code]))
  }

  const removeMissing = ({ currentTarget }: MouseEvent) => {
    if (currentTarget === document.activeElement) focusMain()
    missing.forEach(removeFavorite)
    showToast(`볼 수 없는 종목 ${missing.length}개를 관심 종목에서 뺐습니다.`, () => restore(missing))
  }

  const empty =
    codes.length === 0 ? (
      <>
        아직 담은 종목이 없습니다. <Link to={withDate('/stocks')}>종목 목록</Link>에서 별을 눌러 담아 보세요.
      </>
    ) : stocks.length === 0 ? (
      '이 날짜에 볼 수 있는 관심 종목이 없습니다.'
    ) : (
      `${market === 'KOSPI' ? '코스피' : '코스닥'} 관심 종목이 없습니다. 시장을 전체로 바꿔 보세요.`
    )

  return (
    <div className="watchlist">
      <div className="head">
        <h1>관심 종목</h1>
        <DatePicker />
      </div>
      <PastNotice asOf={data?.asOf} />
      <div className="bar">
        <MarketFilter />
        <span className="dim end">{`${favorites.length} / ${FAV_MAX}개`}</span>
      </div>
      {!waiting ? (
        <StockTable
          stocks={sortStocks(shown, sort)}
          sort={sort}
          onSort={setSort}
          empty={empty}
          sector={false}
          onRemoved={onRemoved}
        />
      ) : isError ? (
        <LoadError onRetry={refetch} />
      ) : (
        <Loading />
      )}
      {missing.length > 0 && (
        <div className="gone">
          {`${date ? '이 날짜에' : '지금'} 볼 수 없는 종목 ${missing.length}개`}
          {!date && (
            <button type="button" onClick={removeMissing}>
              빼기
            </button>
          )}
        </div>
      )}
      <p className="tip">
        관심 종목은 이 브라우저에만 저장됩니다. 다른 기기에서는 보이지 않고, 브라우저 데이터를 지우면 사라집니다.
      </p>
    </div>
  )
}
