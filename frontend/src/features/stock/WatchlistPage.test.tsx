import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { act, cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react'
import { createMemoryRouter } from 'react-router'
import { RouterProvider } from 'react-router/dom'
import { afterEach, beforeEach, expect, test, vi } from 'vitest'
import { mockResponse } from '../../shared/api/mock.ts'
import { save } from '../../shared/storage.ts'
import { Toast } from '../../shared/Toast.tsx'
import { hideToast } from '../../shared/toast.ts'
import { WatchlistPage } from './WatchlistPage.tsx'

const mock = async (url: URL) => {
  const { status, body } = mockResponse(url)
  return Response.json(body, { status })
}
let requests: Record<string, string>[] = []
let respond = mock

beforeEach(() => {
  requests = []
  respond = mock
  vi.stubGlobal('fetch', (input: unknown) => {
    const url = new URL(String(input), 'http://localhost')
    if (url.pathname !== '/api/stocks') return mock(url)
    requests.push(Object.fromEntries(url.searchParams))
    return respond(url)
  })
})

afterEach(() => {
  act(hideToast)
  cleanup()
  vi.unstubAllGlobals()
  save('ml.market', 'ALL')
  save('ml.fav', [])
  localStorage.clear()
})

// 화면을 연 뒤에 부르면, 다른 탭이 바꿨지만 storage 이벤트가 아직 오지 않은 상태다
const store = (codes: unknown[]) => localStorage.setItem('ml.fav', JSON.stringify(codes))
const saved = () => JSON.parse(localStorage.getItem('ml.fav')!) as string[]

// 앱의 Layout 대신 초점을 받을 main과 안내만 둔다
const Screen = () => (
  <>
    <main tabIndex={-1}>
      <WatchlistPage />
    </main>
    <Toast />
  </>
)

const renderPage = (path = '/watchlist') =>
  render(
    <QueryClientProvider client={new QueryClient({ defaultOptions: { queries: { retry: false } } })}>
      <RouterProvider router={createMemoryRouter([{ path: '*', Component: Screen }], { initialEntries: [path] })} />
    </QueryClientProvider>,
  )

const button = (name: string) => screen.getByRole<HTMLButtonElement>('button', { name })
const link = (name: string) => screen.findByRole('link', { name })
// 어느 응답에도 없는, 볼 수 없는 종목이다
const gone = (length: number) => Array.from({ length }, (_, i) => `GON${100 + i}`)

test('거른 뒤 0개면 조회하지 않는다', async () => {
  store(['T0001', 1])
  renderPage()

  expect(await screen.findByText(/아직 담은 종목이 없습니다/)).toBeTruthy()
  expect(screen.getByText('0 / 100개')).toBeTruthy()
  await waitFor(() => expect(button('이전 거래일').disabled).toBe(false))
  expect(requests).toEqual([])
})

test('산업군으로 정렬하면 산업군이 없는 종목은 어느 방향이든 맨 뒤다', async () => {
  store(['T00001', 'T00013', 'T00415'])
  renderPage()
  await link('달빛중공업')
  const names = () =>
    screen.getAllByRole('link', { name: /달빛중공업|서강디펜스|고요상사/ }).map((a) => a.textContent)

  fireEvent.click(button('산업군'))
  expect(names()).toEqual(['서강디펜스', '달빛중공업', '고요상사'])
  fireEvent.click(button('산업군'))
  expect(names()).toEqual(['달빛중공업', '서강디펜스', '고요상사'])
})

test('형식이 맞는 서로 다른 종목코드를 100개까지만 보내고, 보내지 않은 종목은 볼 수 없는 종목으로 빼지 않는다', async () => {
  store(['T0001', 'T00001', null, 'T00001', ...gone(99), 'T00013'])
  const before = localStorage.getItem('ml.fav')
  renderPage()

  await link('달빛중공업')
  expect(requests).toEqual([{ codes: ['T00001', ...gone(99)].join() }])
  expect(localStorage.getItem('ml.fav')).toBe(before)

  expect(await screen.findByText(/지금 볼 수 없는 종목 99개/)).toBeTruthy()
  fireEvent.click(button('빼기'))
  expect(saved()).toEqual(['T00001', 'T00013'])
})

test('최근 날짜에서 볼 수 없는 종목만 빼고 취소할 수 있다. 다른 시장의 종목은 볼 수 없는 종목이 아니다', async () => {
  store(['T00001', 'T00021', ...gone(2)])
  renderPage()
  await link('은하수반도체')
  fireEvent.click(button('코스피'))
  expect(screen.queryByText('은하수반도체')).toBeNull()
  expect(screen.getByText('4 / 100개')).toBeTruthy()
  expect(screen.getByText(/지금 볼 수 없는 종목 2개/)).toBeTruthy()

  store(['T00001', 'T00021', ...gone(2), 'T00013'])
  fireEvent.click(button('빼기'))
  expect(saved()).toEqual(['T00001', 'T00021', 'T00013'])

  store(['T00001', 'T00021', 'T00013', 'T00360'])
  fireEvent.click(button('취소'))
  expect(saved().toSorted()).toEqual([...gone(2), 'T00001', 'T00013', 'T00021', 'T00360'])
})

test('지난 날짜에서는 "빼기"가 없고, 불러오는 중이거나 실패하면 볼 수 없는 종목으로 세지 않는다', async () => {
  store(['T00001', 'T00377', ...gone(1)])
  renderPage('/watchlist?date=2026-12-23')
  expect(await screen.findByText(/이 날짜에 볼 수 없는 종목 1개/)).toBeTruthy()
  expect(screen.queryByRole('button', { name: '빼기' })).toBeNull()

  const expectNotCounted = () => {
    expect(screen.queryByText(/볼 수 없는 종목/)).toBeNull()
    expect(screen.queryByRole('button', { name: '빼기' })).toBeNull()
  }
  respond = () => Promise.reject(new TypeError('연결 실패'))
  fireEvent.click(button('최근 날짜로'))
  expectNotCounted()
  await screen.findByRole('alert')
  expectNotCounted()

  let answer = () => {}
  respond = (url) => new Promise((resolve) => (answer = () => resolve(mock(url))))
  fireEvent.click(button('다시 시도'))
  await waitFor(() => expect(screen.queryByRole('alert')).toBeNull())
  expectNotCounted()

  // 옛샘정수(T00377)는 지금 상장폐지되어 최근 날짜에는 없다
  answer()
  expect(await screen.findByText(/지금 볼 수 없는 종목 2개/)).toBeTruthy()
  expect(button('빼기')).toBeTruthy()
})

test('별로 빼면 종목 이름을 알리고 초점을 main으로 옮긴다. 취소하면 그 종목만 다시 담는다', async () => {
  store(['T00001', 'T00013'])
  renderPage()
  await link('서강디펜스')
  const star = button('서강디펜스 관심 종목')
  act(() => star.focus())
  fireEvent.click(star)

  expect(saved()).toEqual(['T00001'])
  expect(screen.getByText('관심 종목에서 뺐습니다: 서강디펜스')).toBeTruthy()
  await link('달빛중공업')
  expect(screen.queryByRole('link', { name: '서강디펜스' })).toBeNull()
  expect(document.activeElement).toBe(screen.getByRole('main'))

  store(['T00001', 'T00021'])
  respond = () => new Promise(() => {}) // 다시 담은 종목의 응답을 기다리는 동안
  fireEvent.click(button('취소'))
  expect(saved().toSorted()).toEqual(['T00001', 'T00013', 'T00021'])
  await waitFor(() => expect(requests.at(-1)?.codes).toContain('T00013'))
  expect(screen.queryByText(/볼 수 없는 종목/)).toBeNull()
})

test.each([
  ['100개가 찼으면 담지 않고 알린다', gone(100), 1],
  ['이미 다시 담겼으면 그대로 둔다', ['T00001', 'T00013'], 0],
])('취소할 때 %s. 다른 곳의 초점은 옮기지 않는다', async (_, others, notices) => {
  store(['T00001', 'T00013'])
  renderPage()
  await link('서강디펜스')
  act(() => button('전체').focus())
  fireEvent.click(button('서강디펜스 관심 종목'))
  await link('달빛중공업')

  store(others)
  fireEvent.click(button('취소'))
  expect(saved()).toEqual(others)
  expect(screen.queryAllByText('관심 종목은 100개까지 담을 수 있습니다.')).toHaveLength(notices)
  expect(document.activeElement).toBe(button('전체'))
})
