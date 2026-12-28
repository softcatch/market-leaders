import { useQuery } from '@tanstack/react-query'
import { useEffect } from 'react'
import { tradingDatesQuery } from '../api/queries.ts'
import { useAsOf, useSetDate } from './useAsOf.ts'

const korean = (date: string) => {
  const [year, month, day] = date.split('-').map(Number)
  return `${year}년 ${month}월 ${day}일`
}

// asOf는 응답이 실제로 쓴 날짜다. 응답이 없거나 실패해도 최근 날짜로 돌아갈 수 있게 버튼은 보여준다
export function PastNotice({ asOf }: { asOf: string | undefined }) {
  const { date, ready } = useAsOf()
  const setDate = useSetDate()
  const { data, refetch } = useQuery(tradingDatesQuery())
  const last = data?.data.dates.at(-1)
  // 화면을 열어 둔 사이 새 기준일이 공개되면 날짜 칸만 옛 날짜로 남으므로, 두 값이 바뀔 때만 목록을 다시 받는다
  useEffect(() => {
    if (asOf && last && asOf > last) void refetch()
  }, [asOf, last, refetch])
  const past = ready && date !== undefined
  return (
    <p className="past" role="status" hidden={!past}>
      {past && (
        <>
          <span>
            {asOf && (
              <>
                {asOf !== date && `${korean(date)}은 휴장일이라 `}
                <b>{korean(asOf)}</b> 결과를 보고 있습니다. 산업군은 지금의 분류를 썼습니다.
              </>
            )}
          </span>
          {/* 누르는 동안 날짜 칸을 떠나면 안내 줄 높이가 바뀌어 버튼이 밀리므로 초점을 옮기지 않는다 */}
          <button
            type="button"
            onMouseDown={(event) => event.preventDefault()}
            onClick={() => setDate(undefined)}
          >
            최근 날짜로
          </button>
        </>
      )}
    </p>
  )
}
