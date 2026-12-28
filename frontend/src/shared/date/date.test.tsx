import { QueryClient, QueryClientProvider, useQuery } from '@tanstack/react-query'
import { act, cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react'
import { createMemoryRouter } from 'react-router'
import { RouterProvider } from 'react-router/dom'
import { afterEach, beforeEach, expect, test, vi } from 'vitest'
import { leadersQuery } from '../api/queries.ts'
import { DatePicker } from './DatePicker.tsx'
import { PastNotice } from './PastNotice.tsx'
import { useAsOf } from './useAsOf.ts'

// 지어낸 거래일. 사이에 빠진 날은 모두 휴장일로 본다
const FIRST = '2025-02-27'
const LAST = '2025-12-24'
const DATES = [
  FIRST, '2025-02-28', '2025-03-04', '2025-03-13', '2025-03-14', '2025-03-17',
  '2025-10-02', '2025-10-10', // 연휴
  '2025-12-22', LAST, // 최근 기준일 바로 앞이 휴장일
]

type Request = { date: string | null; answer: () => void }
let requests: Request[] = []
let holdLeaders = false
let failLeaders = false
let tradingDates: () => Promise<Response>
let published: string[] // 서버가 지금까지 공개한 거래일

const success = (asOf: string, data: unknown) => Response.json({ success: true, asOf, data })
const datesResponse = (dates = published) => success(dates.at(-1) ?? '', { dates })

beforeEach(() => {
  requests = []
  published = DATES
  holdLeaders = false
  failLeaders = false
  tradingDates = async () => datesResponse()
  // 취소를 무시하고 늦게라도 응답하는 서버를 흉내 낸다. 휴장일은 앞 거래일로 답한다
  vi.stubGlobal('fetch', (input: unknown) => {
    const { pathname, searchParams } = new URL(String(input), 'http://localhost')
    if (pathname === '/api/trading-dates') return tradingDates()
    const date = searchParams.get('date')
    return new Promise<Response>((resolve, reject) => {
      const answer = () => {
        if (failLeaders) reject(new TypeError('연결 실패'))
        else resolve(success(published.findLast((day) => !date || day <= date) ?? '', {}))
      }
      requests.push({ date, answer })
      if (!holdLeaders) answer()
    })
  })
})

afterEach(() => {
  cleanup()
  vi.unstubAllGlobals()
  vi.unstubAllEnvs()
  localStorage.clear()
  sessionStorage.clear()
})

function Page() {
  const { date, ready, dayWord } = useAsOf()
  const { data } = useQuery({ ...leadersQuery({ date }), enabled: ready })
  return (
    <>
      <h1>시험 화면</h1>
      <DatePicker />
      <PastNotice asOf={data?.asOf} />
      <p data-testid="result">{data && `${data.asOf} ${dayWord} ${date === undefined ? '최근' : '지난'}`}</p>
    </>
  )
}

const renderAt = (...initialEntries: string[]) => {
  const router = createMemoryRouter([{ path: '*', Component: Page }], { initialEntries })
  render(
    <QueryClientProvider client={new QueryClient({ defaultOptions: { queries: { retry: false } } })}>
      <RouterProvider router={router} />
    </QueryClientProvider>,
  )
  return {
    router,
    params: () => Object.fromEntries(new URLSearchParams(router.state.location.search)),
  }
}

const button = (name: string) => screen.getByRole<HTMLButtonElement>('button', { name })
const input = () => screen.getByLabelText<HTMLInputElement>('기준 날짜')
const pick = (value: string) => fireEvent.change(input(), { target: { value } })
const wait = () => act(() => new Promise<void>((resolve) => setTimeout(resolve, 20)))

const korean = (date: string) => {
  const [year, month, day] = date.split('-').map(Number)
  return `${year}년 ${month}월 ${day}일`
}

const expectLatest = async () => {
  await waitFor(() => expect(screen.getByTestId('result').textContent).toBe(`${LAST} 오늘 최근`))
  expect(input().value).toBe(LAST)
  expect(button('다음 거래일').disabled).toBe(true)
  expect(button('이전 거래일').disabled).toBe(false)
  expect(screen.queryByRole('button', { name: '최근 날짜로' })).toBeNull()
  expect(screen.queryByText(/보고 있습니다|휴장일/)).toBeNull()
}

// asked를 넘기면 휴장일을 고른 경우다
const expectPast = async (shown: string, asked?: string) => {
  await waitFor(() => expect(screen.getByTestId('result').textContent).toBe(`${shown} 이날 지난`))
  expect(input().value).toBe(shown)
  expect(button('최근 날짜로')).toBeTruthy()
  const holiday = asked ? `${korean(asked)}은 휴장일이라 ` : ''
  expect(screen.getByRole('status').textContent?.replace(/\s+/g, ' ').replace('최근 날짜로', '').trim()).toBe(
    `${holiday}${korean(shown)} 결과를 보고 있습니다. 산업군은 지금의 분류를 썼습니다.`,
  )
}

test('처음에는 최근 기준일이고 다음 거래일 버튼이 비활성이다', async () => {
  const { params } = renderAt('/')

  await expectLatest()
  expect(params()).toEqual({})
  expect(requests.map(({ date }) => date)).toEqual([null])
  expect([input().type, input().min, input().max]).toEqual(['date', FIRST, LAST])
  expect(screen.getByText('종가 기준')).toBeTruthy()
})

test('첫날에는 이전 거래일 버튼이 비활성이다', async () => {
  renderAt(`/?date=${FIRST}`)

  await expectPast(FIRST)
  expect(button('이전 거래일').disabled).toBe(true)
  expect(button('다음 거래일').disabled).toBe(false)
})

test.each([
  ['주말', '2025-03-14', '다음 거래일', '2025-03-17'],
  ['연휴', '2025-10-10', '이전 거래일', '2025-10-02'],
  ['연휴', '2025-10-02', '다음 거래일', '2025-10-10'],
  ['연휴 가운데를 고른 뒤', '2025-10-07', '이전 거래일', '2025-03-17'],
  ['연휴 가운데를 고른 뒤', '2025-10-07', '다음 거래일', '2025-10-10'],
])('%s: %s에서 "%s"을 누르면 휴장일을 건너뛰어 %s로 간다', async (_, from, name, to) => {
  const { params } = renderAt(`/?date=${from}`)
  await waitFor(() => expect(button(name).disabled).toBe(false))

  fireEvent.click(button(name))

  await expectPast(to)
  expect(params()).toEqual({ date: to })
  expect(requests.at(-1)?.date).toBe(to)
})

test('최근 기준일 바로 앞이 휴장일이어도 이전, 다음 거래일로 오간다', async () => {
  const { params } = renderAt('/')
  await expectLatest()

  fireEvent.click(button('이전 거래일'))
  await expectPast('2025-12-22')
  fireEvent.click(button('다음 거래일'))
  await expectLatest()
  expect(params()).toEqual({})

  // 휴장일을 골라도 최근 기준일이 아니라 그 앞 거래일이다
  pick('2025-12-23')
  await expectPast('2025-12-22', '2025-12-23')
  fireEvent.click(button('다음 거래일'))
  await expectLatest()
  expect(params()).toEqual({})
})

test.each([
  ['2025-03-15', '2025-03-14'],
  ['2025-10-08', '2025-10-02'],
])('휴장일 %s을 고르면 %s 결과와 휴장일 안내가 보인다', async (asked, shown) => {
  const { params } = renderAt('/')
  await expectLatest()

  pick(asked)
  fireEvent.blur(input())

  await expectPast(shown, asked)
  expect(params()).toEqual({ date: asked })
  expect(requests.at(-1)?.date).toBe(asked)
})

test('"최근 날짜로"를 누르면 최근 날짜로 돌아가고 주소의 다른 값은 남는다', async () => {
  const { params } = renderAt('/stocks?sort=rs&date=2025-03-14&page=2')
  await expectPast('2025-03-14')

  fireEvent.click(button('최근 날짜로'))

  await expectLatest()
  expect(params()).toEqual({ sort: 'rs', page: '2' })
})

test('날짜를 골라도 주소의 다른 값은 남고, 최근 날짜를 고르면 date가 빠진다', async () => {
  const { params } = renderAt('/stocks?sort=rs&page=2')
  await expectLatest()

  pick('2025-03-14')
  await expectPast('2025-03-14')
  expect(params()).toEqual({ sort: 'rs', page: '2', date: '2025-03-14' })

  pick(LAST)
  await expectLatest()
  expect(params()).toEqual({ sort: 'rs', page: '2' })
})

test('연도를 치는 중의 값에는 날짜를 바꾸지 않고, 치던 값도 지우지 않는다', async () => {
  const { params } = renderAt('/?date=2025-10-02')
  await expectPast('2025-10-02')

  for (const typing of ['0002-03-14', '0020-03-14', '0202-03-14']) {
    pick(typing)
    await wait()
    expect(input().value).toBe(typing)
    expect(params()).toEqual({ date: '2025-10-02' })
  }
  expect(requests.map(({ date }) => date)).toEqual(['2025-10-02'])

  pick('2025-03-14')
  await expectPast('2025-03-14')
  expect(params()).toEqual({ date: '2025-03-14' })
})

test.each([
  ['첫 거래일 앞', '2025-02-26'],
  ['마지막 거래일 뒤', '2025-12-25'],
  ['비운 값', ''],
])('입력이 %s이면 날짜를 바꾸지 않고, 입력을 떠나면 보고 있는 날짜로 돌아온다', async (_, value) => {
  const { params } = renderAt('/?date=2025-03-14')
  await expectPast('2025-03-14')

  pick(value)
  await wait()
  expect(params()).toEqual({ date: '2025-03-14' })
  fireEvent.blur(input())

  await expectPast('2025-03-14')
  expect(requests.map(({ date }) => date)).toEqual(['2025-03-14'])
})

test('새로고침해도 같은 날짜이고, 날짜를 저장소에 담지 않는다', async () => {
  const { router } = renderAt('/')
  await expectLatest()
  pick('2025-03-15')
  await expectPast('2025-03-14', '2025-03-15')
  expect([localStorage.length, sessionStorage.length]).toEqual([0, 0])

  const { pathname, search } = router.state.location
  cleanup()
  renderAt(pathname + search)
  await expectPast('2025-03-14', '2025-03-15')

  // 주소에 date 없이 새로 들어오면 최근 기준일이다
  cleanup()
  renderAt('/')
  await expectLatest()
})

test('뒤로 가기로 앞서 본 날짜로 돌아간다', async () => {
  const { router } = renderAt('/')
  await expectLatest()
  pick('2025-03-14')
  await expectPast('2025-03-14')
  fireEvent.click(button('이전 거래일'))
  await expectPast('2025-03-13')

  await act(() => router.navigate(-1))
  await expectPast('2025-03-14')
  await act(() => router.navigate(-1))
  await expectLatest()
})

test.each([
  'abc', '', '20250314', '2025-3-14', '2025-03-14T00:00', '2025-02-30', '2025-04-31', '2025-02-26', '2025-12-25', '9999-12-31',
])('주소의 date가 "%s"이면 최근 기준일을 보여주고 요청에 넣지 않는다', async (date) => {
  renderAt(`/?date=${date}`)

  await expectLatest()
  expect(requests.map((request) => request.date)).toEqual([null])
})

test('주소의 date가 최근 기준일과 같으면 최근 날짜로 본다', async () => {
  renderAt(`/?date=${LAST}`)

  await expectLatest()
  expect(requests.map(({ date }) => date)).toEqual([null])
})

test('날짜 A의 응답이 B보다 늦게 와도 B의 결과가 보인다', async () => {
  const [a, b] = ['2025-03-13', '2025-03-14']
  const { params } = renderAt('/')
  await expectLatest()
  holdLeaders = true
  const requested = (date: string) =>
    waitFor(() => {
      const request = requests.find((each) => each.date === date)
      if (!request) throw new Error(`${date} 요청이 없다`)
      return request
    })

  pick(a)
  const late = await requested(a)
  pick(b)
  const early = await requested(b)
  // 응답을 받기 전에는 휴장일이라고 알리지 않는다
  expect(screen.queryByText(/휴장일/)).toBeNull()

  early.answer()
  await expectPast(b)
  late.answer()
  await wait()

  await expectPast(b)
  expect(params()).toEqual({ date: b })
})

const expectPickerDisabled = () => {
  for (const control of [button('이전 거래일'), input(), button('다음 거래일')]) {
    expect(control.disabled).toBe(true)
  }
  expect(screen.getByRole('heading', { name: '시험 화면' })).toBeTruthy()
  expect(screen.queryByRole('alert')).toBeNull()
  expect(screen.queryByRole('status')?.textContent ?? '').toBe('')
}

test('거래일 목록을 받기 전에는 날짜 선택이 비활성이고 주소의 날짜로 요청하지 않는다', async () => {
  let arrive = () => {}
  tradingDates = () => new Promise((resolve) => (arrive = () => resolve(datesResponse())))
  renderAt('/?date=2025-03-14')
  await wait()

  expectPickerDisabled()
  expect(requests).toEqual([])

  arrive()
  await expectPast('2025-03-14')
  expect(input().disabled).toBe(false)
  expect(requests.map(({ date }) => date)).toEqual(['2025-03-14'])
})

test('거래일 목록을 받지 못하면 날짜 선택이 비활성이고 화면은 열려 있다', async () => {
  tradingDates = () => Promise.reject(new TypeError('연결 실패'))
  renderAt('/')
  await wait()

  expectPickerDisabled()
})

test.each([
  ['거래일', '2025-03-14', '2025-03-14'],
  ['휴장일', '2025-03-15', '2025-03-14'],
  // 범위 확인은 서버에 맡긴다
  ['마지막 거래일 뒤', '2026-01-05', LAST],
])('거래일 목록을 받지 못해도 주소의 date가 %s이면 그 날짜로 요청한다', async (_, asked, shown) => {
  tradingDates = () => Promise.reject(new TypeError('연결 실패'))
  const { params } = renderAt(`/?date=${asked}`)

  await waitFor(() => expect(screen.getByTestId('result').textContent).toBe(`${shown} 이날 지난`))
  expect(requests.map(({ date }) => date)).toEqual([asked])
  expect(params()).toEqual({ date: asked })
  // 목록이 없어도 휴장일인지는 응답의 asOf로 안다
  expect(screen.queryByText(/휴장일/) !== null).toBe(asked !== shown)
  for (const control of [button('이전 거래일'), input(), button('다음 거래일')]) expect(control.disabled).toBe(true)

  fireEvent.click(button('최근 날짜로'))
  await waitFor(() => expect(screen.getByTestId('result').textContent).toBe(`${LAST} 오늘 최근`))
  expect(params()).toEqual({})
})

test.each(['/', '/?date=', '/?date=abc', '/?date=2025-3-14', '/?date=2025-02-30'])(
  '거래일 목록을 받지 못했고 주소가 %s이면 최근 날짜로 요청한다',
  async (path) => {
    tradingDates = () => Promise.reject(new TypeError('연결 실패'))
    renderAt(path)

    await waitFor(() => expect(screen.getByTestId('result').textContent).toBe(`${LAST} 오늘 최근`))
    expect(requests.map(({ date }) => date)).toEqual([null])
    expectPickerDisabled()
  },
)

test('받지 못한 거래일 목록을 다시 받는 동안에도 화면 데이터를 요청한다', async () => {
  const refetch = vi.fn(() => new Promise<Response>(() => {}))
  tradingDates = () => Promise.reject(new TypeError('연결 실패'))
  renderAt('/?date=2025-03-14')
  await waitFor(() => expect(screen.getByTestId('result').textContent).toBe('2025-03-14 이날 지난'))

  // 창에 다시 돌아오면 목록을 다시 요청한다
  tradingDates = refetch
  fireEvent(window, new Event('visibilitychange'))
  await waitFor(() => expect(refetch).toHaveBeenCalled())
  await wait()
  fireEvent.click(button('최근 날짜로'))

  await waitFor(() => expect(screen.getByTestId('result').textContent).toBe(`${LAST} 오늘 최근`))
})

test.each(['실패해도', '아직 오지 않아도'])(
  '지난 날짜의 응답이 %s "최근 날짜로"를 누를 수 있고 휴장일이라고 알리지 않는다',
  async (how) => {
    if (how === '실패해도') failLeaders = true
    else holdLeaders = true
    const { params } = renderAt('/?date=2025-03-15')
    await waitFor(() => expect(requests).toHaveLength(1))
    await wait()

    expect(screen.queryByText(/휴장일|보고 있습니다/)).toBeNull()
    failLeaders = holdLeaders = false
    fireEvent.click(button('최근 날짜로'))

    await expectLatest()
    expect(params()).toEqual({})
  },
)

test('입력에 초점이 있는 동안에는 친 휴장일이 남고, 떠나면 보고 있는 거래일이 된다', async () => {
  renderAt('/')
  await expectLatest()

  input().focus()
  pick('2025-03-15')
  await waitFor(() => expect(screen.getByTestId('result').textContent).toBe('2025-03-14 이날 지난'))
  expect(input().value).toBe('2025-03-15')

  act(() => input().blur())
  await expectPast('2025-03-14', '2025-03-15')
})

test('입력에 초점을 둔 채 뒤로 가도 보고 있는 날짜가 보인다', async () => {
  const { router } = renderAt('/')
  await expectLatest()

  input().focus()
  pick('2025-03-14')
  await expectPast('2025-03-14')
  pick('2025-10-07')
  await waitFor(() => expect(requests.at(-1)?.date).toBe('2025-10-07'))

  await act(() => router.navigate(-1))
  await expectPast('2025-03-14')
  await act(() => router.navigate(-1))
  await expectLatest()
  expect(document.activeElement).toBe(input())
})

test.each([
  ['거래일', '2025-03-14', { date: '2025-03-14' }],
  ['휴장일', '2025-03-15', { date: '2025-03-15' }],
  ['최근 기준일', LAST, {}],
])('같은 %s을 다시 쳐도 방문 기록이 쌓이지 않는다', async (_, day, expected) => {
  const { router, params } = renderAt('/?date=2025-03-04')
  await expectPast('2025-03-04')

  input().focus()
  for (const value of [day, '0202-03-14', day, '0020-03-14', day]) pick(value)
  await wait()
  expect(params()).toEqual(expected)

  await act(() => router.navigate(-1))
  await expectPast('2025-03-04')
})

test('화면을 열어 둔 사이 새 기준일이 공개되면 날짜 칸이 새 날짜가 되고, 이전 거래일은 바로 앞 거래일이다', async () => {
  published = DATES.slice(0, -1)
  renderAt('/')
  await waitFor(() => expect(screen.getByTestId('result').textContent).toBe('2025-12-22 오늘 최근'))
  fireEvent.click(button('이전 거래일'))
  await expectPast('2025-10-10')

  published = DATES
  fireEvent.click(button('최근 날짜로'))
  await waitFor(() => expect(input().value).toBe(LAST))
  await expectLatest()

  fireEvent.click(button('이전 거래일'))
  await expectPast('2025-12-22')
})

test('거래일 목록이 계속 옛 날짜여도 같은 asOf에는 한 번만 다시 받는다', async () => {
  const fetchDates = vi.fn(async () => datesResponse(DATES.slice(0, -1)))
  tradingDates = fetchDates
  renderAt('/')
  await waitFor(() => expect(screen.getByTestId('result').textContent).toBe(`${LAST} 오늘 최근`))
  for (let i = 0; i < 5; i++) await wait()

  // 처음 한 번과 다시 받기 한 번
  expect(fetchDates.mock.calls.length).toBeLessThanOrEqual(2)
  expect(input().disabled).toBe(false)
})

test.each([
  ['최근 날짜', '/', DATES, LAST],
  ['지난 날짜', '/?date=2025-03-14', DATES, '2025-03-14'],
  ['목록이 옛 날짜일 때 지난 날짜', '/?date=2025-03-14', DATES.slice(0, -1), '2025-03-14'],
  ['휴장일', '/?date=2025-03-15', DATES, '2025-03-14'],
])('asOf가 거래일 목록 안이면 목록을 다시 받지 않는다: %s', async (_, path, dates, shown) => {
  const fetchDates = vi.fn(async () => datesResponse(dates))
  tradingDates = fetchDates
  renderAt(path)
  await waitFor(() => expect(screen.getByTestId('result').textContent).toContain(shown))
  await wait()

  expect(fetchDates).toHaveBeenCalledTimes(1)
})

test('키보드로 들어갈 수 있는 기본 버튼과 입력을 쓴다', async () => {
  renderAt('/?date=2025-03-14')
  await expectPast('2025-03-14')

  for (const control of [button('이전 거래일'), input(), button('다음 거래일'), button('최근 날짜로')]) {
    expect(['BUTTON', 'INPUT']).toContain(control.tagName)
    expect(control.tabIndex).toBe(0)
    control.focus()
    expect(document.activeElement).toBe(control)
  }
})

test.each([
  ['Pacific/Kiritimati', -840],
  ['Pacific/Pago_Pago', 660],
])('시간대가 %s여도 같은 날짜를 보여준다', async (zone, offset) => {
  vi.stubEnv('TZ', zone)
  expect(new Date().getTimezoneOffset()).toBe(offset)
  const { params } = renderAt('/')
  await expectLatest()

  pick('2025-03-15')
  await expectPast('2025-03-14', '2025-03-15')
  fireEvent.click(button('다음 거래일'))
  await expectPast('2025-03-17')
  expect(params()).toEqual({ date: '2025-03-17' })
})
