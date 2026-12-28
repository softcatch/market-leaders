import { useAsOf, useSetDate } from './useAsOf.ts'

const korean = (date: string) => {
  const [year, month, day] = date.split('-').map(Number)
  return `${year}년 ${month}월 ${day}일`
}

// asOf는 응답이 실제로 쓴 날짜다. 응답이 없거나 실패해도 최근 날짜로 돌아갈 수 있게 버튼은 보여준다
export function PastNotice({ asOf }: { asOf: string | undefined }) {
  const { date, ready } = useAsOf()
  const setDate = useSetDate()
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
          <button type="button" onClick={() => setDate(undefined)}>
            최근 날짜로
          </button>
        </>
      )}
    </p>
  )
}
