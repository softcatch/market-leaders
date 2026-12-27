import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { act, cleanup, render, screen, within } from '@testing-library/react'
import { createMemoryRouter } from 'react-router'
import { RouterProvider } from 'react-router/dom'
import { afterEach, expect, test, vi } from 'vitest'
import { showToast } from '../shared/toast.ts'
import { routes } from './routes.ts'

afterEach(() => {
  cleanup()
  vi.restoreAllMocks()
})

const renderApp = () =>
  render(
    <QueryClientProvider client={new QueryClient()}>
      <RouterProvider router={createMemoryRouter(routes, { initialEntries: ['/stocks'] })} />
    </QueryClientProvider>,
  )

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
