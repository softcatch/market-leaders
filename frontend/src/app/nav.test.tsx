import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { cleanup, render, screen, within } from '@testing-library/react'
import { createMemoryRouter } from 'react-router'
import { RouterProvider } from 'react-router/dom'
import { afterEach, expect, test } from 'vitest'
import { routes } from './routes.ts'

afterEach(cleanup)

const renderAt = (path: string) =>
  render(
    <QueryClientProvider client={new QueryClient()}>
      <RouterProvider router={createMemoryRouter(routes, { initialEntries: [path] })} />
    </QueryClientProvider>,
  )

const findMenu = () => screen.findByRole('navigation', { name: '주요 메뉴' })

test('주요 메뉴에 링크 5개가 순서대로 있다', async () => {
  renderAt('/')

  const links = within(await findMenu()).getAllByRole('link')
  expect(links.map((link) => [link.textContent, link.getAttribute('href')])).toEqual([
    ['주도주', '/'],
    ['종목', '/stocks'],
    ['조건 검색', '/screener'],
    ['산업군', '/sectors'],
    ['관심', '/watchlist'],
  ])
})

test.each([
  ['/', '주도주'],
  ['/stocks/005930', '종목'],
  ['/sectors/1', '산업군'],
  ['/watchlist', '관심'],
])('%s 경로에서 "%s" 메뉴 하나만 현재 메뉴다', async (path, menu) => {
  renderAt(path)
  await findMenu()

  // 메뉴 밖의 브랜드 링크에 표시가 붙는 것도 잡으려고 문서 전체에서 찾는다
  const current = [...document.querySelectorAll('[aria-current]')]
  expect(current.map((el) => [el.textContent, el.getAttribute('aria-current')])).toEqual([
    [menu, 'page'],
  ])
})
