import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { act, cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react'
import { createMemoryRouter } from 'react-router'
import { RouterProvider } from 'react-router/dom'
import { afterEach, beforeEach, expect, test, vi } from 'vitest'
import { mockResponse } from '../../shared/api/mock.ts'
import type { StockList } from '../../shared/api/types.ts'
import { save } from '../../shared/storage.ts'
import { StockListPage } from './StockListPage.tsx'

let requests: Record<string, string>[] = []

// 가짜 종목은 한 쪽뿐이라 어느 쪽을 불러도 첫 쪽의 종목으로 답하고 모두 3쪽이라고 알린다
beforeEach(() => {
  requests = []
  vi.stubGlobal('scrollTo', vi.fn())
  vi.stubGlobal('fetch', async (input: unknown) => {
    const url = new URL(String(input), 'http://localhost')
    if (url.pathname !== '/api/stocks') return Response.json(mockResponse(url).body)
    requests.push(Object.fromEntries(url.searchParams))
    url.searchParams.delete('page')
    const body = mockResponse(url).body as { data: StockList }
    return Response.json({ ...body, data: { ...body.data, totalCount: 120, totalPages: 3 } })
  })
})

afterEach(() => {
  cleanup()
  vi.unstubAllGlobals()
  save('ml.market', 'ALL')
  localStorage.clear()
})

// 앱의 Layout 대신 초점을 받을 main만 둔다
const Screen = () => (
  <main tabIndex={-1}>
    <StockListPage />
  </main>
)

const renderPage = () =>
  render(
    <QueryClientProvider client={new QueryClient({ defaultOptions: { queries: { retry: false } } })}>
      <RouterProvider router={createMemoryRouter([{ path: '*', Component: Screen }], { initialEntries: ['/stocks'] })} />
    </QueryClientProvider>,
  )

const button = (name: string) => screen.findByRole<HTMLButtonElement>('button', { name })

test('산업군은 열, 보조 줄, 정렬 메뉴 어디에도 없다', async () => {
  renderPage()
  await screen.findByRole('link', { name: '달빛중공업' })
  expect(screen.getByRole('main').textContent).not.toMatch(/산업군|조선/)
})

test('정렬, 신고가만 보기, 시장, 날짜는 함께 요청되고, 하나를 바꿀 때마다 1쪽으로 돌아간다', async () => {
  renderPage()
  expect(await screen.findByText('120종목')).toBeTruthy()
  expect(requests[0]).toMatchObject({ sort: 'rs' })

  const steps: [() => Promise<unknown>, Record<string, string>][] = [
    [async () => fireEvent.click(await button('종목')), { sort: 'name', dir: 'asc' }],
    [async () => fireEvent.click(screen.getByRole('checkbox', { name: '52주 신고가만 보기' })), { newHigh: 'true' }],
    [async () => fireEvent.click(await button('코스닥')), { market: 'KOSDAQ' }],
    [async () => fireEvent.click(await button('이전 거래일')), { date: '2026-12-23' }],
  ]
  let expected = {}
  for (const [change, added] of steps) {
    fireEvent.click(await button('2'))
    await waitFor(() => expect(requests.at(-1)?.page).toBe('2'))
    const before = requests.length

    await change()
    expected = { ...expected, ...added }
    await waitFor(() => expect(requests.at(-1)).toMatchObject(expected))
    // 새 조건의 2쪽을 잠깐이라도 요청하면 안 된다
    expect(requests.slice(before).map(({ page = '1' }) => page)).toEqual(['1'])
    expect((await button('1')).getAttribute('aria-current')).toBe('page')
  }
})

test('"다음"으로 마지막 쪽에 가서 버튼이 비활성이 되어도 초점은 main에 있다', async () => {
  renderPage()
  fireEvent.click(await button('2'))
  await waitFor(() => expect(requests.at(-1)?.page).toBe('2'))
  const next = await button('다음')
  act(() => next.focus())
  fireEvent.click(next)

  await waitFor(() => expect(requests.at(-1)?.page).toBe('3'))
  await waitFor(async () => expect((await button('다음')).disabled).toBe(true))
  expect(document.activeElement).toBe(screen.getByRole('main'))
})
