import { useQuery } from '@tanstack/react-query'
import { type ReactNode, useEffect, useState } from 'react'
import { useParams } from 'react-router'
import { ApiError } from '../../shared/api/client.ts'
import { sectorQuery, sectorSeriesQuery, stocksQuery } from '../../shared/api/queries.ts'
import type { Market, MarketFilter as MarketScope, SectorDetail } from '../../shared/api/types.ts'
import { BackButton } from '../../shared/BackButton.tsx'
import { DatePicker } from '../../shared/date/DatePicker.tsx'
import { PastNotice } from '../../shared/date/PastNotice.tsx'
import { useAsOf } from '../../shared/date/useAsOf.ts'
import { useListParams } from '../../shared/listParams.ts'
import { useMarket } from '../../shared/market.ts'
import { MarketFilter } from '../../shared/MarketFilter.tsx'
import { LoadError, Loading } from '../../shared/RequestStatus.tsx'
import { sortStocks, STOCK_SORTS } from '../../shared/sortStocks.ts'
import { StockTable } from '../../shared/StockTable.tsx'
import { IndexChart } from './IndexChart.tsx'
import { marketName } from './marketName.ts'
import { RankChange, Rate } from './parts.tsx'
import './sector.css'

// 조회 기간의 거래일 수. 등락률이 N거래일 전과 비교한 값이 되도록 점은 하나 더 그린다
const PERIODS = [
  [63, '3개월'],
  [126, '6개월'],
  [252, '1년'],
  [756, '3년'],
  [Infinity, '전체'],
] as const
// 소속 종목 표에는 산업군 열이 없다
const SORT_KEYS = STOCK_SORTS.filter((key) => key !== 'sector')
const BENCHMARKS = ['KOSPI', 'KOSDAQ'] as const

const defaultBenchmark = (market: MarketScope): Market => (market === 'KOSDAQ' ? 'KOSDAQ' : 'KOSPI')

const isUnavailable = (error: Error | null) => error instanceof ApiError && error.code === 'SECTOR-001'

const SectorUnavailable = () => (
  <>
    <div className="title">
      <BackButton />
    </div>
    <div className="none" role="status">
      볼 수 없는 산업군입니다.
    </div>
  </>
)

export function SectorDetailPage() {
  const { id = '' } = useParams()
  return (
    <div className="sector-detail">
      {/^[1-9]\d*$/.test(id) ? (
        <Detail key={id} id={Number(id)} />
      ) : (
        <SectorUnavailable />
      )}
    </div>
  )
}

function Detail({ id }: { id: number }) {
  const { date, ready } = useAsOf()
  const [market] = useMarket()
  const [days, setDays] = useState<number>(126)
  const { sortOf, setSort } = useListParams()
  const sort = sortOf(SORT_KEYS)
  const [benchmark, setBenchmark] = useState(() => defaultBenchmark(market))
  // 요청을 보내기 전에 되돌려, 이전 시장의 비교 지수를 부르지 않는다
  const [seenMarket, setSeenMarket] = useState(market)
  if (market !== seenMarket) {
    setSeenMarket(market)
    setBenchmark(defaultBenchmark(market))
  }

  const detail = useQuery({ ...sectorQuery(id, { market, date }), enabled: ready })
  const series = useQuery({ ...sectorSeriesQuery(id, { market, benchmark, to: date }), enabled: ready })
  const stocks = useQuery({ ...stocksQuery({ market, sectorId: id, date }), enabled: ready })

  // 최근 날짜를 보는 사이 새 기준일이 공개되면, 먼저 새 날짜로 온 응답에 나머지를 맞춘다
  const asOfs = [detail.data?.asOf, series.data?.asOf, stocks.data?.asOf]
  const newest = date ? undefined : asOfs.reduce((a, b) => (b && (!a || b > a) ? b : a))
  useCatchUp(detail, newest)
  useCatchUp(series, newest)
  useCatchUp(stocks, newest)

  const sector = detail.data?.data
  // 시장이나 날짜를 바꾸는 동안에도, 바꾼 뒤 요약값을 받지 못해도 제목과 범례에 이름을 남긴다
  const [name, setName] = useState('산업군 상세')
  if (sector && sector.name !== name) setName(sector.name)

  if (isUnavailable(detail.error) || isUnavailable(series.error)) return <SectorUnavailable />

  return (
    <>
      <div className="head">
        <div className="who">
          <BackButton />
          <h1>{name}</h1>
        </div>
        <DatePicker />
      </div>
      <PastNotice asOf={detail.data?.asOf} />
      <div className="bar">
        <MarketFilter />
        <span className="dim">
          {sector?.categoryName}
          {sector && sector.stockCount > 0 && `, ${sector.stockCount}종목`}
          {sector &&
            sector.stockCount > 0 &&
            market === 'ALL' &&
            ` (코스피 ${sector.kospiCount}, 코스닥 ${sector.stockCount - sector.kospiCount})`}
        </span>
      </div>
      {sector ? (
        sector.stockCount > 0 && <Facts sector={sector} />
      ) : detail.isError ? (
        <LoadError onRetry={detail.refetch} />
      ) : (
        <Loading />
      )}
      <div className="tool">
        <div className="seg" role="group" aria-label="조회 기간">
          {PERIODS.map(([value, label]) => (
            <button key={value} type="button" aria-pressed={value === days} onClick={() => setDays(value)}>
              {label}
            </button>
          ))}
        </div>
        <div>
          비교 지수{' '}
          <div className="seg" role="group" aria-label="비교 지수">
            {BENCHMARKS.map((value) => (
              <button key={value} type="button" aria-pressed={value === benchmark} onClick={() => setBenchmark(value)}>
                {marketName(value)}
              </button>
            ))}
          </div>
        </div>
      </div>
      <div className="box">
        {series.data ? (
          <IndexChart points={series.data.data.points} days={days} name={name} benchmark={marketName(benchmark)} />
        ) : series.isError ? (
          <LoadError onRetry={series.refetch} />
        ) : (
          <Loading />
        )}
      </div>
      <p className="tip">
        그룹 지수는 소속 종목 등락률의 단순 평균을 이어 만들었습니다. 과거에도 지금의 산업군 분류를 적용했습니다.
      </p>
      <h2>
        소속 종목<span>{stocks.data?.data.totalCount}</span>
      </h2>
      {stocks.data ? (
        <StockTable
          stocks={sortStocks(stocks.data.data.stocks, sort)}
          sort={sort}
          onSort={setSort}
          sector={false}
          empty={
            market === 'ALL'
              ? '이 산업군에는 종목이 없습니다.'
              : `이 산업군에는 ${marketName(market)} 종목이 없습니다. 시장을 전체로 바꿔 보세요.`
          }
        />
      ) : stocks.isError ? (
        <LoadError onRetry={stocks.refetch} />
      ) : (
        <Loading />
      )}
    </>
  )
}

// 응답의 날짜나 newest가 바뀔 때만 다시 받으므로, 서버가 계속 옛 날짜로 답해도 되풀이하지 않는다
function useCatchUp({ data, refetch }: { data?: { asOf: string }; refetch: () => unknown }, newest?: string) {
  const asOf = data?.asOf
  useEffect(() => {
    if (asOf && newest && asOf < newest) void refetch()
  }, [asOf, newest, refetch])
}

function Facts({ sector: s }: { sector: SectorDetail }) {
  const percent = (part: number) => `${((part / s.stockCount) * 100).toFixed(0)}%`
  return (
    <dl className="facts">
      <Fact name="등락률">
        <Rate value={s.changeRate} />
      </Fact>
      <Fact name="그룹 RS">{s.rs ?? '-'}</Fact>
      <Fact name="순위">
        {s.rank === null ? '-' : `${s.rank}위`}
        {s.rank !== null ? (
          <small>
            {s.rankedCount}개 중, 1개월 전보다 <RankChange value={s.rankChange} />
          </small>
        ) : (
          s.stockCount < 3 && <small>3종목 미만</small>
        )}
      </Fact>
      <Fact name="신고가 비율">
        {percent(s.newHighCount)}
        <small>{s.newHighCount}종목</small>
      </Fact>
      <Fact name="평균 대비 거래량">
        {s.volumeRatio === null ? (
          '-'
        ) : (
          <>
            {s.volumeRatio.toFixed(1)}배<small>중앙값</small>
          </>
        )}
      </Fact>
      <Fact name="50일선 위 종목">
        {percent(s.aboveMa50Count)}
        <small>{s.aboveMa50Count}종목</small>
      </Fact>
    </dl>
  )
}

const Fact = ({ name, children }: { name: string; children: ReactNode }) => (
  <div>
    <dt>{name}</dt>
    <dd>{children}</dd>
  </div>
)
