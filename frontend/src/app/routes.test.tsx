import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { cleanup, render, screen } from '@testing-library/react'
import { createMemoryRouter } from 'react-router'
import { RouterProvider } from 'react-router/dom'
import { afterEach, test } from 'vitest'
import { routes } from './routes.ts'

afterEach(cleanup)

test.each([
  ['/', '주도주 보드'],
  ['/stocks', '종목'],
  ['/screener', '조건 검색'],
  ['/watchlist', '관심 종목'],
  ['/stocks/x', '볼 수 없는 종목입니다.'],
  ['/sectors', '산업군'],
  ['/sectors/1', '산업군 상세'],
  ['/privacy', '개인정보처리방침'],
])('%s 경로에 "%s" 문구가 보인다', async (path, text) => {
  render(
    <QueryClientProvider client={new QueryClient()}>
      <RouterProvider router={createMemoryRouter(routes, { initialEntries: [path] })} />
    </QueryClientProvider>,
  )

  await screen.findByText(text, { selector: 'h1, [role=status]' })
})
