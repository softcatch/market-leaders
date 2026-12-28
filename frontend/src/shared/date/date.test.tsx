import { QueryClient, QueryClientProvider, useQuery } from '@tanstack/react-query'
import { act, cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react'
import { createMemoryRouter } from 'react-router'
import { RouterProvider } from 'react-router/dom'
import { afterEach, beforeEach, expect, test, vi } from 'vitest'
import { leadersQuery } from '../api/queries.ts'
import { Toast } from '../Toast.tsx'
import { hideToast } from '../toast.ts'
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
  act(hideToast)
  cleanup()
  vi.restoreAllMocks()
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
      <Toast />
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
const input = () => screen.getByLabelText<HTMLInputElement>('기준 날짜, 연월일 순서')
const calendar = () => screen.getByLabelText<HTMLInputElement>('달력에서 고르기')
const dotted = (date: string) => date.replaceAll('-', '.')
const notice = () => document.querySelector('.past')?.textContent ?? ''

// 브라우저처럼 maxlength를 넘는 글자는 잘린다
const type = (text: string) => {
  act(() => input().focus())
  const { maxLength } = input()
  fireEvent.input(input(), { target: { value: maxLength < 0 ? text : text.slice(0, maxLength) } })
}
const enter = () => {
  const allowed = fireEvent.keyDown(input(), { key: 'Enter', code: 'Enter' })
  if (allowed && input().form) fireEvent.submit(input().form!)
}
const leave = () => act(() => input().blur())
const pick = (value: string) => {
  type(value)
  enter()
}
const pickInCalendar = (value: string) => fireEvent.change(calendar(), { target: { value } })

const FORMAT_MESSAGE = '날짜를 2026.12.24처럼 연, 월, 일 순서로 입력해 주세요.'
const RANGE_MESSAGE = `${dotted(FIRST)}부터 ${dotted(LAST)}까지 고를 수 있습니다.`
const expectNoToast = () => expect(screen.queryByText(/입력해 주세요|고를 수 있습니다/)).toBeNull()
const wait = () => act(() => new Promise<void>((resolve) => setTimeout(resolve, 20)))

const korean = (date: string) => {
  const [year, month, day] = date.split('-').map(Number)
  return `${year}년 ${month}월 ${day}일`
}

const expectLatest = async () => {
  await waitFor(() => expect(screen.getByTestId('result').textContent).toBe(`${LAST} 오늘 최근`))
  expect([input().value, calendar().value]).toEqual([dotted(LAST), LAST])
  expect(button('다음 거래일').disabled).toBe(true)
  expect(button('이전 거래일').disabled).toBe(false)
  expect(screen.queryByRole('button', { name: '최근 날짜로' })).toBeNull()
  expect(screen.queryByText(/보고 있습니다|휴장일/)).toBeNull()
}

// asked를 넘기면 휴장일을 고른 경우다
const expectPast = async (shown: string, asked?: string) => {
  await waitFor(() => expect(screen.getByTestId('result').textContent).toBe(`${shown} 이날 지난`))
  expect([input().value, calendar().value]).toEqual([dotted(shown), shown])
  expect(button('최근 날짜로')).toBeTruthy()
  const holiday = asked ? `${korean(asked)}은 휴장일이라 ` : ''
  expect(notice().replace(/\s+/g, ' ').replace('최근 날짜로', '').trim()).toBe(
    `${holiday}${korean(shown)} 결과를 보고 있습니다. 산업군은 지금의 분류를 썼습니다.`,
  )
}

test('처음에는 최근 기준일이고 다음 거래일 버튼이 비활성이다', async () => {
  const { params } = renderAt('/')

  await expectLatest()
  expect(params()).toEqual({})
  expect(requests.map(({ date }) => date)).toEqual([null])
  expect(input().type).not.toBe('date')
  expect(input().getAttribute('inputmode')).toBe('numeric')
  expect([calendar().type, calendar().min, calendar().max, calendar().tabIndex]).toEqual(['date', FIRST, LAST, -1])
  expect(screen.getByText('종가 기준')).toBeTruthy()
})

test.each([
  ['주말', '2025-03-14', '다음 거래일', '2025-03-17'],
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

test('휴장일을 고르면 앞 거래일 결과와 휴장일 안내가 보이고, 날짜를 저장소에 담지 않는다', async () => {
  const [asked, shown] = ['2025-03-15', '2025-03-14']
  const { params } = renderAt('/')
  await expectLatest()

  pick(asked)
  await expectPast(shown, asked)
  leave()
  await wait()

  await expectPast(shown, asked)
  expect(params()).toEqual({ date: asked })
  expect(requests.at(-1)?.date).toBe(asked)
  expect([localStorage.length, sessionStorage.length]).toEqual([0, 0])
})

test('날짜를 골라도 주소의 다른 값은 남고, 최근 날짜를 고르거나 "최근 날짜로"를 누르면 date가 빠진다', async () => {
  const { params } = renderAt('/stocks?sort=rs&page=2')
  await expectLatest()

  pick('2025-03-14')
  await expectPast('2025-03-14')
  expect(params()).toEqual({ sort: 'rs', page: '2', date: '2025-03-14' })

  pick(LAST)
  await expectLatest()
  expect(params()).toEqual({ sort: 'rs', page: '2' })

  pick('2025-03-14')
  await expectPast('2025-03-14')
  fireEvent.click(button('최근 날짜로'))
  await expectLatest()
  expect(params()).toEqual({ sort: 'rs', page: '2' })
})

test('치는 중에는 주소와 요청이 그대로이고 친 값이 남으며, Enter를 누르면 바뀐다', async () => {
  const { params } = renderAt('/?date=2025-10-02')
  await expectPast('2025-10-02')

  const text = '2025.03.14'
  for (let length = 0; length <= text.length; length++) {
    type(text.slice(0, length))
    await wait()
    expect(input().value).toBe(text.slice(0, length))
    expect(params()).toEqual({ date: '2025-10-02' })
    expectNoToast()
  }
  expect(requests.map(({ date }) => date)).toEqual(['2025-10-02'])

  enter()
  await expectPast('2025-03-14')
  expect(params()).toEqual({ date: '2025-03-14' })
  expect(requests.map(({ date }) => date)).toEqual(['2025-10-02', '2025-03-14'])
})

test.each(['20250304', '2025/03/04', '2025-3-4', ' 2025.03.04 '])('"%s"를 치고 칸을 떠나면 2025.03.04로 바뀐다', async (text) => {
  const { params } = renderAt('/')
  await expectLatest()

  type(text)
  leave()

  await expectPast('2025-03-04')
  expect(params()).toEqual({ date: '2025-03-04' })
  expect(requests.at(-1)?.date).toBe('2025-03-04')
  expectNoToast()
})

test('달력에서 고르면 날짜가 바뀌고, 달력에서 지우면 그대로다', async () => {
  const { params } = renderAt('/?sort=rs')
  await expectLatest()

  pickInCalendar('2025-03-15')
  await expectPast('2025-03-14', '2025-03-15')
  expect(params()).toEqual({ sort: 'rs', date: '2025-03-15' })

  pickInCalendar('')
  await wait()
  await expectPast('2025-03-14', '2025-03-15')
  expect(params()).toEqual({ sort: 'rs', date: '2025-03-15' })

  pickInCalendar(LAST)
  await expectLatest()
  expect(params()).toEqual({ sort: 'rs' })
})

// 휴대폰처럼 칸을 떠나자마자 클릭이 온다. 하나의 act로 묶어 그 사이에 화면이 다시 그려지지 않게 한다
const leaveByClicking = (target: HTMLElement) =>
  act(() => {
    if (fireEvent.mouseDown(target)) input().blur()
    fireEvent.mouseUp(target)
    fireEvent.click(target)
  })

test('날짜를 치고 바로 "이전 거래일"을 누르면 친 날짜를 기준으로 간다', async () => {
  const { params } = renderAt('/?date=2025-10-02')
  await expectPast('2025-10-02')

  type('20250314')
  leaveByClicking(button('이전 거래일'))
  await wait()

  await expectPast('2025-03-13')
  expect(params()).toEqual({ date: '2025-03-13' })
  expectNoToast()
})

// 코드로 준 초점은 마우스로 눌러도 테두리가 남는다
test.each(['이전 거래일', '다음 거래일'])('"%s"을 마우스로 누르면 친 날짜를 먼저 반영하고 버튼에 초점을 주지 않는다', async (name) => {
  const { params } = renderAt('/?date=2025-10-02')
  await expectPast('2025-10-02')

  type('20250314')
  fireEvent.mouseDown(button(name))

  expect(document.activeElement).toBe(document.body)
  await expectPast('2025-03-14')
  expect(params()).toEqual({ date: '2025-03-14' })
})

test('Enter 뒤 초점이 남은 칸을 다시 누르면 전체 선택되고, 치는 중에 누르면 그대로다', async () => {
  renderAt('/?date=2025-10-02')
  await expectPast('2025-10-02')
  const selection = () => [input().selectionStart, input().selectionEnd]
  const clickAt = async (caret: number) => {
    input().setSelectionRange(caret, caret)
    fireEvent.click(input())
    await wait()
  }

  pick('20250314')
  await expectPast('2025-03-14')
  await wait()
  expect(selection()).toEqual([0, 10])
  expect(document.activeElement).toBe(input())
  await clickAt(4)
  expect(selection()).toEqual([0, 10])

  type('2025.03')
  await clickAt(4)
  expect(selection()).toEqual([4, 4])
})

// iOS Safari는 버튼을 눌러도 입력칸의 초점이 남는다
test('날짜를 치던 채로 최근 날짜로 간 뒤 칸을 떠나도 친 값을 쓰지 않는다', async () => {
  const { params } = renderAt('/?date=2025-10-02')
  await expectPast('2025-10-02')

  type('20250314')
  fireEvent.click(button('최근 날짜로'))
  await waitFor(() => expect(params()).toEqual({}))
  leave()
  await wait()

  await expectLatest()
  expect(params()).toEqual({})
  expectNoToast()
})

test('달력에 초점이 남아 있어도 숫자 키로 날짜가 바뀌지 않게 막고, 단축키와 Tab은 막지 않는다', async () => {
  renderAt('/')
  await expectLatest()

  act(() => calendar().focus())
  for (const key of '0123456789') expect(fireEvent.keyDown(calendar(), { key }), key).toBe(false)
  for (const init of [{ key: '1', metaKey: true }, { key: '1', ctrlKey: true }, { key: 'Tab' }, { key: 'Tab', shiftKey: true }]) {
    expect(fireEvent.keyDown(calendar(), init), JSON.stringify(init)).toBe(true)
  }
})

test('휴장일을 보다가 보이는 앞 거래일을 다시 치고 Enter를 눌러도 주소와 안내가 그대로다', async () => {
  const { params } = renderAt('/?date=2025-03-15')
  await expectPast('2025-03-14', '2025-03-15')

  // 값이 그대로면 입력 이벤트가 나지 않으므로 한 글자를 지웠다가 다시 친다
  type('2025.03.1')
  pick('2025.03.14')
  await wait()
  leave()
  await wait()

  await expectPast('2025-03-14', '2025-03-15')
  expect(params()).toEqual({ date: '2025-03-15' })
  expect(requests).toHaveLength(1)
  expectNoToast()
})

test('한글 조합 중의 Enter는 처리하지 않고, 조합이 끝난 뒤의 Enter로 한 번만 처리한다', async () => {
  const { router, params } = renderAt('/?date=2025-03-04')
  await expectPast('2025-03-04')

  type('2025.03.13')
  fireEvent.compositionStart(input())
  fireEvent.keyDown(input(), { key: 'Enter', code: 'Enter', keyCode: 229, isComposing: true })
  await wait()
  expect(input().value).toBe('2025.03.13')
  expect(params()).toEqual({ date: '2025-03-04' })
  expectNoToast()

  fireEvent.compositionEnd(input())
  // Safari는 조합을 끝낸 Enter를 isComposing 없이 keyCode 229로 보낸다
  fireEvent.keyDown(input(), { key: 'Enter', code: 'Enter', keyCode: 229 })
  await wait()
  expect(input().value).toBe('2025.03.13')
  expect(params()).toEqual({ date: '2025-03-04' })
  expectNoToast()

  enter()
  await expectPast('2025-03-13')
  leave()
  await wait()
  expect(requests.map(({ date }) => date)).toEqual(['2025-03-04', '2025-03-13'])

  await act(() => router.navigate(-1))
  await expectPast('2025-03-04')
})

test('첫 거래일을 입력해 고를 수 있고, 첫날에는 이전 거래일 버튼이 비활성이다', async () => {
  const { params } = renderAt('/')
  await expectLatest()

  pick(dotted(FIRST))

  await expectPast(FIRST)
  expect(params()).toEqual({ date: FIRST })
  expect(button('이전 거래일').disabled).toBe(true)
  expect(button('다음 거래일').disabled).toBe(false)
  expectNoToast()
})

test.each([
  ['없는 날짜', '2025.02.30', FORMAT_MESSAGE],
  ['빈 칸', '', FORMAT_MESSAGE],
  ['구분 기호 없이 7자리', '2025031', FORMAT_MESSAGE],
  ['첫 거래일 앞', '2025.02.26', RANGE_MESSAGE],
  ['마지막 거래일 뒤', '2025.12.25', RANGE_MESSAGE],
])('%s(%s)를 입력하면 이유를 한 번 알리고 보던 날짜로 되돌린다', async (_, text, message) => {
  const { params } = renderAt('/?date=2025-03-14')
  await expectPast('2025-03-14')

  const expectRestored = async () => {
    await wait()
    await expectPast('2025-03-14')
    expect(params()).toEqual({ date: '2025-03-14' })
    expect(requests.map(({ date }) => date)).toEqual(['2025-03-14'])
  }

  pick(text)
  expect(screen.getByText(message)).toBeTruthy()
  await expectRestored()

  // 안내를 닫은 뒤 칸을 떠나도 다시 뜨지 않는다
  act(hideToast)
  leave()
  await expectRestored()
  expectNoToast()

  // Enter 없이 떠나도 똑같이 알린다
  type(text)
  leave()
  expect(screen.getByText(message)).toBeTruthy()
  await expectRestored()
})

test.each([
  'abc', '2025-02-30', '2025-02-26', '2025-12-25', LAST,
])('주소의 date가 "%s"이면 최근 기준일을 보여주고 요청에 넣지 않는다', async (date) => {
  renderAt(`/?date=${date}`)

  await expectLatest()
  expect(requests.map((request) => request.date)).toEqual([null])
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
  for (const control of [button('이전 거래일'), input(), calendar(), button('다음 거래일')]) {
    expect(control.disabled).toBe(true)
  }
  expect(screen.getByRole('heading', { name: '시험 화면' })).toBeTruthy()
  expect(screen.queryByRole('alert')).toBeNull()
  expect(notice()).toBe('')
  expectNoToast()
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
  expect([input().disabled, calendar().disabled]).toEqual([false, false])
  expect(requests.map(({ date }) => date)).toEqual(['2025-03-14'])
})

test.each([
  ['거래일', '2025-03-14', '2025-03-14'],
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
  for (const control of [button('이전 거래일'), input(), calendar(), button('다음 거래일')]) {
    expect(control.disabled).toBe(true)
  }

  fireEvent.click(button('최근 날짜로'))
  await waitFor(() => expect(screen.getByTestId('result').textContent).toBe(`${LAST} 오늘 최근`))
  expect(params()).toEqual({})
})

test.each(['/', '/?date=2025-02-30'])(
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

test('지난 날짜의 응답이 실패해도 "최근 날짜로"를 누를 수 있고 휴장일이라고 알리지 않는다', async () => {
  failLeaders = true
  const { params } = renderAt('/?date=2025-03-15')
  await waitFor(() => expect(requests).toHaveLength(1))
  await wait()

  expect(screen.queryByText(/휴장일|보고 있습니다/)).toBeNull()
  failLeaders = false
  fireEvent.click(button('최근 날짜로'))

  await expectLatest()
  expect(params()).toEqual({})
})

test('치는 중에 거래일 목록이 다시 받아져도 친 값이 남는다', async () => {
  published = DATES.slice(0, -1)
  const { params } = renderAt('/')
  await waitFor(() => expect(screen.getByTestId('result').textContent).toBe('2025-12-22 오늘 최근'))
  fireEvent.click(button('이전 거래일'))
  await expectPast('2025-10-10')
  // 새 기준일의 응답이 오면 목록을 다시 받는다
  holdLeaders = true
  published = DATES
  fireEvent.click(button('최근 날짜로'))
  await waitFor(() => expect(requests.at(-1)?.date).toBeNull())

  type('2025.03.1')
  act(() => requests.at(-1)?.answer())
  await waitFor(() => expect(calendar().max).toBe(LAST))
  await wait()
  expect(input().value).toBe('2025.03.1')
  expect(params()).toEqual({})

  holdLeaders = false
  pick('2025.03.14')
  await expectPast('2025-03-14')
})

test('입력에 초점을 둔 채 뒤로 가도 보고 있는 날짜가 보인다', async () => {
  const { router } = renderAt('/')
  await expectLatest()

  pick('2025-03-14')
  await expectPast('2025-03-14')
  pick('2025-10-07')
  await waitFor(() => expect(requests.at(-1)?.date).toBe('2025-10-07'))

  await act(() => router.navigate(-1))
  await expectPast('2025-03-14')

  // 치다 만 값도 주소의 날짜로 바뀌고, 떠날 때 다시 쓰이지 않는다
  type('2025.1')
  await act(() => router.navigate(-1))
  await expectLatest()
  expect(document.activeElement).toBe(input())
  leave()
  await wait()
  await expectLatest()
  expectNoToast()
})

test.each([
  ['거래일', '2025-03-14'],
  ['휴장일', '2025-03-15'],
])('같은 %s을 다시 입력해도 방문 기록이 쌓이지 않는다', async (_, day) => {
  const { router, params } = renderAt('/?date=2025-03-04')
  await expectPast('2025-03-04')

  for (const value of [day, dotted(day), day]) {
    pick(value)
    await wait()
  }
  leave()
  await wait()
  expect(params()).toEqual({ date: day })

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
  await waitFor(() => expect(input().value).toBe(dotted(LAST)))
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
  ['최근 날짜', '/', LAST],
  ['휴장일', '/?date=2025-03-15', '2025-03-14'],
])('asOf가 거래일 목록 안이면 목록을 다시 받지 않는다: %s', async (_, path, shown) => {
  const fetchDates = vi.fn(async () => datesResponse())
  tradingDates = fetchDates
  renderAt(path)
  await waitFor(() => expect(screen.getByTestId('result').textContent).toContain(shown))
  await wait()

  expect(fetchDates).toHaveBeenCalledTimes(1)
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
