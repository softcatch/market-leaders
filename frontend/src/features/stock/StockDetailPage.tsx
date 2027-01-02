import { queryOptions, useQuery, useQueryClient } from '@tanstack/react-query'
import { type ReactNode, useState } from 'react'
import { Link, useParams } from 'react-router'
import { ApiError } from '../../shared/api/client.ts'
import { type candlesQuery, stockQuery } from '../../shared/api/queries.ts'
import type { StockDetail } from '../../shared/api/types.ts'
import { BackButton } from '../../shared/BackButton.tsx'
import { ChartToolbar } from '../../shared/chart/ChartToolbar.tsx'
import { useDateLink } from '../../shared/date/useAsOf.ts'
import { count, won } from '../../shared/format.ts'
import { MarketBadge } from '../../shared/MarketBadge.tsx'
import { NewListing } from '../../shared/NewListing.tsx'
import { Loading, LoadError, StockUnavailable } from '../../shared/RequestStatus.tsx'
import { StarButton } from '../../shared/StarButton.tsx'
import { StockMark } from '../../shared/StockMark.tsx'
import { CandlePanel } from './CandlePanel.tsx'
import { firstCandles, type Interval } from './candleRange.ts'
import './StockDetailPage.css'

const INTERVALS: [Interval, string][] = [
  ['day', '일'],
  ['week', '주'],
  ['month', '월'],
  ['year', '년'],
]

// 이동평균선의 기간 단위
const UNITS = { day: '일', week: '주', month: '개월', year: '년' }

const isUnavailable = (error: Error | null) => error instanceof ApiError && error.code === 'STOCK-001'

// 요약값이 없어 제목을 그리지 못할 때 상자 위에 뒤로 버튼만 둔다
const WithBack = ({ children }: { children: ReactNode }) => (
  <>
    <div className="title">
      <BackButton />
    </div>
    {children}
  </>
)

const Unavailable = () => (
  <WithBack>
    <StockUnavailable />
  </WithBack>
)

export function StockDetailPage() {
  const { code = '' } = useParams()
  return (
    <div className="stock-detail">
      {/^[0-9A-Za-z]{6}$/.test(code) ? <Detail key={code} code={code} /> : <Unavailable />}
    </div>
  )
}

// 차트의 요청 구간을 기준일로 정하므로 요약값을 먼저 받는다
function Detail({ code }: { code: string }) {
  const { data, error, refetch } = useQuery(stockQuery(code))
  if (isUnavailable(error)) return <Unavailable />
  if (data) return <Stock stock={data.data} asOf={data.asOf} />
  return <WithBack>{error ? <LoadError onRetry={refetch} /> : <Loading />}</WithBack>
}

// 기준일이 다르면 수정주가의 기준도 다르므로, 화면의 기준일과 다른 봉은 받지 않은 것으로 한다.
// 새 기준일이 공개된 것이면 요약값을 다시 받는다. 화면의 기준일이 바뀌면 캐시 키가 달라져 봉도 새로 받는다
const candlesAt = (code: string, asOf: string, { queryKey, queryFn }: ReturnType<typeof candlesQuery>) =>
  queryOptions({
    queryKey: [...queryKey, asOf],
    queryFn: async (context) => {
      const result = await queryFn!(context)
      if (result.asOf === asOf) return result
      if (result.asOf > asOf) await context.client.fetchQuery({ ...stockQuery(code), retry: false })
      throw new Error('봉의 기준일이 화면과 다릅니다.')
    },
  })

function Stock({ stock: s, asOf }: { stock: StockDetail; asOf: string }) {
  const withDate = useDateLink()
  const [interval, setInterval] = useState<Interval>('day')
  const client = useQueryClient()
  const { data, error, refetch } = useQuery(candlesAt(s.code, asOf, firstCandles(s.code, interval, asOf)))
  if (isUnavailable(error)) return <Unavailable />

  const [, month, day] = asOf.split('-').map(Number)
  const sign = s.priceChange > 0 ? '+' : s.priceChange < 0 ? '−' : ''
  return (
    <>
      <div className="head">
        <div>
          <div className="title">
            <div className="who">
              <BackButton />
              <StockMark name={s.name} />
              <h1>{s.name}</h1>
            </div>
            <span className="dim">{s.code}</span>
            <MarketBadge market={s.market} />
            <NewListing rs={s.rs} />
            {s.rs === null && <span className="dim">RS는 상장하고 1년 뒤부터 나옵니다</span>}
            <div className="who">
              {s.sector ? (
                <Link className="dim" to={withDate(`/sectors/${s.sector.id}`)}>
                  {s.sector.name}
                </Link>
              ) : (
                <span className="dim">미정</span>
              )}
              <StarButton code={s.code} name={s.name} />
            </div>
          </div>
          <div className="price">
            <b>{count(s.closePrice)}원</b>
            <span className={sign === '+' ? 'up' : sign ? 'down' : 'dim'}>
              {sign}
              {count(Math.abs(s.priceChange))}원 ({s.changeRate === null ? '-' : `${Math.abs(s.changeRate).toFixed(2)}%`})
            </span>
            <span className="dim">
              {month}월 {day}일 종가
            </span>
          </div>
        </div>
        <a
          className="dart"
          href={`https://dart.fss.or.kr/dsab007/main.do?autoSearch=Y&option=corp&textCrpNm=${s.code}&publicType=A001&publicType=A002&publicType=A003&publicType=A004&publicType=A005`}
          target="_blank"
          rel="noopener noreferrer"
        >
          정기공시 보기 <small>DART</small> <span aria-hidden="true">↗</span>
          <span className="sr">(새 창)</span>
        </a>
      </div>
      <dl className="facts">
        <Fact name="1일 범위">
          <Range low={s.lowPrice} high={s.highPrice} close={s.closePrice} />
        </Fact>
        <Fact name="52주 범위">
          <Range low={s.low52w} high={s.high52w} close={s.closePrice} />
        </Fact>
        <Fact name="RS">{s.rs ?? '-'}</Fact>
        <Fact name="평균 대비 거래량">{s.volumeRatio === null ? '-' : `${s.volumeRatio.toFixed(1)}배`}</Fact>
        <Fact name="거래대금">{won(s.tradingValue)}원</Fact>
        <Fact name="시가총액">{won(s.marketCap)}원</Fact>
      </dl>
      <ChartToolbar unit={UNITS[interval]}>
        <div className="units" role="group" aria-label="봉 단위">
          {INTERVALS.map(([key, label]) => (
            <button key={key} type="button" aria-pressed={key === interval} onClick={() => setInterval(key)}>
              {label}
            </button>
          ))}
        </div>
      </ChartToolbar>
      {data ? (
        <CandlePanel
          key={`${interval} ${asOf}`}
          code={s.code}
          asOf={asOf}
          interval={interval}
          recent={data.data.candles}
          load={(query) => client.fetchQuery(candlesAt(s.code, asOf, query))}
        />
      ) : (
        <div className="box">{error ? <LoadError onRetry={refetch} /> : <Loading />}</div>
      )}
    </>
  )
}

const Fact = ({ name, children }: { name: string; children: ReactNode }) => (
  <div>
    <dt>{name}</dt>
    <dd>{children}</dd>
  </div>
)

function Range({ low, high, close }: { low: number | null; high: number | null; close: number }) {
  if (low === null || high === null) return '-'
  // 상한가로만 거래된 날처럼 저가와 고가가 같으면 가운데에 둔다
  const position = high > low ? ((close - low) / (high - low)) * 100 : 50
  return (
    <div className="rng">
      {count(low)}
      <span>
        <i style={{ left: `${position}%` }} />
      </span>
      {count(high)}
    </div>
  )
}
