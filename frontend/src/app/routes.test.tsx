import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { cleanup, render, screen } from '@testing-library/react'
import { createMemoryRouter } from 'react-router'
import { RouterProvider } from 'react-router/dom'
import { afterEach, expect, test } from 'vitest'
import { routes } from './routes.ts'

afterEach(cleanup)

test.each([
  ['/', '주도주 보드'],
  ['/stocks', '종목 목록'],
  ['/watchlist', '관심 종목'],
  ['/stocks/005930', '종목 상세'],
  ['/sectors', '산업군 목록'],
  ['/sectors/1', '산업군 상세'],
])('%s 경로에 "%s" 제목이 보인다', async (path, title) => {
  render(
    <QueryClientProvider client={new QueryClient()}>
      <RouterProvider router={createMemoryRouter(routes, { initialEntries: [path] })} />
    </QueryClientProvider>,
  )

  expect((await screen.findByRole('heading', { level: 1 })).textContent).toBe(title)
})
