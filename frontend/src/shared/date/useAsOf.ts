import { useQuery } from '@tanstack/react-query'
import { useLocation, useSearchParams } from 'react-router'
import { tradingDatesQuery } from '../api/queries.ts'

// 2월 30일처럼 형식만 맞는 날짜는 받지 않는다. UTC로만 계산해 시간대의 영향을 받지 않는다
export const isDate = (value: string) => {
  const time = /^\d{4}-\d{2}-\d{2}$/.test(value) ? Date.parse(value) : NaN
  return !Number.isNaN(time) && new Date(time).toISOString().slice(0, 10) === value
}

// 주소의 date만 읽는다. 최근 날짜이거나 잘못된 값이면 undefined다
export function useAsOf() {
  const [params] = useSearchParams()
  // 받지 못한 목록을 다시 받는 동안에도 기다리지 않도록 isPending 대신 isFetched를 쓴다
  const { data, isFetched: ready } = useQuery(tradingDatesQuery())
  const dates = data?.data.dates ?? []
  const asked = params.get('date') ?? ''
  // 목록이 없으면 범위 확인은 서버에 맡긴다
  const inRange = dates.length === 0 || (asked >= dates[0] && asked < dates[dates.length - 1])
  const date = isDate(asked) && inRange ? asked : undefined
  return { date, ready, dayWord: date ? '이날' : '오늘' }
}

// 주소의 다른 값은 두고 date를 바꾼다. 날짜가 바뀌면 1쪽부터 본다. undefined면 최근 날짜다
export function useSetDate() {
  const [, setParams] = useSearchParams()
  return (date: string | undefined) =>
    setParams(
      (params) => {
        if (date) params.set('date', date)
        else params.delete('date')
        params.delete('page')
        return params
      },
      // 휴대폰은 날짜 칸을 떠나자마자 클릭이 오므로, 그 클릭이 옛 날짜를 쓰지 않게 바로 다시 그린다
      { flushSync: true, preventScrollReset: true },
    )
}

// 다른 화면으로 가는 경로에 지금 주소의 date를 붙인다
export function useDateLink() {
  const date = new URLSearchParams(useLocation().search).get('date') ?? ''
  return (path: string) => (isDate(date) ? `${path}?date=${date}` : path)
}
