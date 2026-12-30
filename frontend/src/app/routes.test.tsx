import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { cleanup, render, screen } from '@testing-library/react'
import { createMemoryRouter } from 'react-router'
import { RouterProvider } from 'react-router/dom'
import { afterEach, expect, test } from 'vitest'
import { routes } from './routes.ts'

afterEach(cleanup)

test.each([
  ['/', '주도주 보드'],
  ['/stocks', '종목'],
  ['/watchlist', '관심 종목'],
  ['/stocks/x', '볼 수 없는 종목입니다.'],
  ['/sectors', '주도주 보드'],
  ['/sectors/1', '주도주 보드'],
])('%s 경로에 "%s" 문구가 보인다', async (path, text) => {
  render(
    <QueryClientProvider client={new QueryClient()}>
      <RouterProvider router={createMemoryRouter(routes, { initialEntries: [path] })} />
    </QueryClientProvider>,
  )

  await screen.findByText(text, { selector: 'h1, [role=status]' })
})

test('산업군 주소는 날짜를 유지한 채 주도주 화면으로 간다', async () => {
  const router = createMemoryRouter(routes, { initialEntries: ['/sectors?date=2026-12-23'] })
  render(
    <QueryClientProvider client={new QueryClient()}>
      <RouterProvider router={router} />
    </QueryClientProvider>,
  )

  await screen.findByText('주도주 보드', { selector: 'h1' })
  expect(router.state.location).toMatchObject({ pathname: '/', search: '?date=2026-12-23' })
})
