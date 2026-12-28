import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { act, cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react'
import { useState } from 'react'
import { createMemoryRouter } from 'react-router'
import { RouterProvider } from 'react-router/dom'
import { afterEach, expect, test, vi } from 'vitest'
import { DatePicker } from '../shared/date/DatePicker.tsx'
import { LoadError, Loading } from '../shared/RequestStatus.tsx'
import { showToast } from '../shared/toast.ts'
import { Layout } from './Layout.tsx'
import { routes } from './routes.ts'

afterEach(() => {
  cleanup()
  vi.restoreAllMocks()
  vi.unstubAllGlobals()
})

const renderApp = (initialEntries = ['/stocks']) => {
  const router = createMemoryRouter(routes, { initialEntries })
  render(
    <QueryClientProvider client={new QueryClient({ defaultOptions: { queries: { retry: false } } })}>
      <RouterProvider router={router} />
    </QueryClientProvider>,
  )
  return router
}

test('모든 화면의 틀에 검색, 출처 표시, 안내가 하나씩 있다', async () => {
  renderApp()

  expect(within(await screen.findByRole('banner')).getByRole('combobox', { name: '종목 검색' })).toBeTruthy()
  expect(
    within(screen.getByRole('contentinfo')).getByText(
      '출처: 금융위원회(공공데이터포털). 투자 권유가 아니며 데이터가 지연되거나 틀릴 수 있습니다.',
    ),
  ).toBeTruthy()
  act(() => showToast('시험 안내'))
  expect(screen.getAllByText('시험 안내')).toHaveLength(1)
})

test('localStorage가 막혀 있어도 화면이 열린다', async () => {
  vi.spyOn(window, 'localStorage', 'get').mockImplementation(() => {
    throw new DOMException('막힘', 'SecurityError')
  })
  renderApp()

  expect(await screen.findByRole('heading', { level: 1, name: '종목 목록' })).toBeTruthy()
  expect(screen.getByRole('combobox', { name: '종목 검색' })).toBeTruthy()
})

test('검색 중에는 결과 목록이 열리지 않고, 실패하면 그 자리에 알리며, 메뉴는 쓸 수 있다', async () => {
  let fail = () => {}
  const fetched = vi.fn(
    () =>
      new Promise((_, reject) => {
        fail = () => reject(new TypeError('연결 실패'))
      }),
  )
  vi.stubGlobal('fetch', fetched)
  renderApp()
  const input = await screen.findByRole('combobox', { name: '종목 검색' })

  fireEvent.change(input, { target: { value: '달빛' } })
  await waitFor(() => expect(fetched).toHaveBeenCalled())
  expect(input.getAttribute('aria-expanded')).toBe('false')
  expect(screen.queryByRole('listbox')).toBeNull()

  fail()
  expect(await screen.findByText('검색하지 못했습니다.', { exact: false })).toBeTruthy()
  expect(screen.queryByText(/찾는 종목이 없습니다/)).toBeNull()

  fireEvent.click(screen.getByRole('link', { name: '산업군' }))
  expect(await screen.findByRole('heading', { level: 1, name: '산업군 목록' })).toBeTruthy()
  expect(screen.queryByText('검색하지 못했습니다.', { exact: false })).toBeNull()
})

test.each(['메뉴로 다른 화면에 가면', '뒤로 가면'])('검색 결과가 열린 채 %s 목록이 닫히고 검색어가 비워진다', async (how) => {
  const found = {
    code: 'T1', name: '달빛하나', market: 'KOSDAQ', sector: { id: 1, name: '조선' },
    closePrice: 1000, changeRate: 1, rs: 50, isDelisted: false, volumeRatio: 1,
    volume: 1, tradingValue: 1000, marketCap: 1000, isNewHigh: false,
  }
  vi.stubGlobal('fetch', async () =>
    Response.json({ success: true, asOf: '2026-12-24', data: { totalCount: 1, totalPages: 1, stocks: [found] } }),
  )
  const router = renderApp(['/sectors', '/stocks'])
  const input = await screen.findByRole<HTMLInputElement>('combobox', { name: '종목 검색' })
  fireEvent.change(input, { target: { value: '달빛' } })
  await screen.findByRole('option')

  if (how === '뒤로 가면') await act(() => router.navigate(-1))
  else fireEvent.click(screen.getByRole('link', { name: '산업군' }))

  expect(await screen.findByRole('heading', { level: 1, name: '산업군 목록' })).toBeTruthy()
  // 화면이 바뀌며 검색창을 새로 그려도 되므로 다시 찾는다
  const after = screen.getByRole<HTMLInputElement>('combobox', { name: '종목 검색' })
  expect(after.value).toBe('')
  expect(after.getAttribute('aria-expanded')).toBe('false')
  expect(screen.queryByRole('listbox')).toBeNull()
})

test.each(['/', '/stocks', '/sectors', '/sectors/1', '/watchlist', '/stocks/T00001'])(
  '%s에서 메뉴로 옮겨도 주소의 date만 이어진다',
  async (from) => {
    const router = renderApp([`${from}?date=2025-03-14&sort=rs&page=2`])
    await screen.findByRole('banner')

    for (const [name, path] of [
      ['산업군', '/sectors'],
      ['관심', '/watchlist'],
      ['종목', '/stocks'],
      ['주도주', '/'],
      ['산업군', '/sectors'],
      ['마켓리더스', '/'],
    ]) {
      fireEvent.click(screen.getByRole('link', { name }))
      await waitFor(() => {
        const { pathname, search } = router.state.location
        expect(pathname + search).toBe(`${path}?date=2025-03-14`)
      })
    }
  },
)

test.each(['', 'abc', '2025-3-14', '2025-02-30'])('주소의 date가 "%s"이면 메뉴로 잇지 않는다', async (date) => {
  renderApp([`/stocks?date=${date}`])
  await screen.findByRole('banner')

  for (const [name, path] of [
    ['마켓리더스', '/'],
    ['주도주', '/'],
    ['종목', '/stocks'],
    ['산업군', '/sectors'],
    ['관심', '/watchlist'],
  ]) {
    expect(screen.getByRole('link', { name }).getAttribute('href')).toBe(path)
  }
})

test('날짜를 치고 바로 메뉴를 누르면 친 날짜를 가지고 간다', async () => {
  const dates = ['2025-03-13', '2025-03-14', '2025-10-02', '2025-12-24'] // 지어낸 거래일
  vi.stubGlobal('fetch', async () => Response.json({ success: true, asOf: '2025-12-24', data: { dates } }))
  const router = createMemoryRouter([{ Component: Layout, children: [{ path: '*', Component: DatePicker }] }], {
    initialEntries: ['/stocks?date=2025-10-02'],
  })
  render(
    <QueryClientProvider client={new QueryClient({ defaultOptions: { queries: { retry: false } } })}>
      <RouterProvider router={router} />
    </QueryClientProvider>,
  )
  const input = await screen.findByLabelText<HTMLInputElement>('기준 날짜, 연월일 순서')
  await waitFor(() => expect(input.disabled).toBe(false))
  act(() => input.focus())
  fireEvent.input(input, { target: { value: '20250314' } })

  // 휴대폰처럼 칸을 떠나자마자 클릭이 온다. 하나의 act로 묶어 그 사이에 화면이 다시 그려지지 않게 한다
  const link = screen.getByRole('link', { name: '산업군' })
  act(() => {
    if (fireEvent.mouseDown(link)) input.blur()
    fireEvent.mouseUp(link)
    fireEvent.click(link)
  })
  await act(() => new Promise<void>((resolve) => setTimeout(resolve, 20)))

  const { pathname, search } = router.state.location
  expect(pathname + search).toBe('/sectors?date=2025-03-14')
  await waitFor(() =>
    expect(screen.getByLabelText<HTMLInputElement>('기준 날짜, 연월일 순서').value).toBe('2025.03.14'),
  )
})

function FailingPage() {
  const [failed, setFailed] = useState(true)
  return failed ? <LoadError onRetry={() => setFailed(false)} /> : <Loading />
}

const renderFailing = async () => {
  const router = createMemoryRouter(
    [{ Component: Layout, children: [{ path: '/stocks', Component: FailingPage }, { path: '*', element: <p>다른 화면</p> }] }],
    { initialEntries: ['/stocks'] },
  )
  render(
    <QueryClientProvider client={new QueryClient()}>
      <RouterProvider router={router} />
    </QueryClientProvider>,
    { reactStrictMode: true },
  )
  return screen.findByRole('button', { name: '다시 시도' })
}

test('화면의 틀 안에서 "다시 시도"가 사라지면 초점이 main으로 가고, main은 Tab 순서에 들지 않는다', async () => {
  const button = await renderFailing()
  act(() => button.focus())
  fireEvent.click(button)

  const main = screen.getByRole('main')
  expect(screen.queryByRole('alert')).toBeNull()
  expect(document.activeElement).toBe(main)
  expect(main.tabIndex).toBe(-1)
})

test('실패한 화면을 처음 그리거나 메뉴로 떠나도 초점을 뺏지 않는다', async () => {
  await renderFailing()
  expect(document.activeElement).toBe(document.body)

  const link = screen.getByRole('link', { name: '산업군' })
  act(() => link.focus())
  fireEvent.click(link)
  expect(await screen.findByText('다른 화면')).toBeTruthy()
  expect(document.activeElement).toBe(link)
})
