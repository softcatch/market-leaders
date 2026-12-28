import { cleanup, fireEvent, render, screen } from '@testing-library/react'
import { afterEach, expect, test, vi } from 'vitest'
import { Pages } from './Pages.tsx'

afterEach(cleanup)

const button = (name: string) => screen.getByRole<HTMLButtonElement>('button', { name })

test('이전, 번호, 다음을 누르면 고른 페이지를 알린다', () => {
  const onPage = vi.fn()
  render(<Pages page={2} totalPages={3} onPage={onPage} />)
  for (const name of ['이전', '다음', '1', '3']) fireEvent.click(button(name))
  expect(onPage.mock.calls).toEqual([[1], [3], [1], [3]])
})

test('첫 페이지의 "이전"과 마지막 페이지의 "다음"만 비활성이고, 지금 페이지를 표시한다', () => {
  const { container, rerender } = render(<Pages page={1} totalPages={3} onPage={vi.fn()} />)
  const state = () => ({
    disabled: screen.getAllByRole<HTMLButtonElement>('button').filter((b) => b.disabled).map((b) => b.textContent),
    current: [...container.querySelectorAll('[aria-current="page"]')].map((b) => b.textContent),
  })
  expect(state()).toEqual({ disabled: ['이전'], current: ['1'] })
  rerender(<Pages page={2} totalPages={3} onPage={vi.fn()} />)
  expect(state()).toEqual({ disabled: [], current: ['2'] })
  rerender(<Pages page={3} totalPages={3} onPage={vi.fn()} />)
  expect(state()).toEqual({ disabled: ['다음'], current: ['3'] })
})

test.each([0, 1])('전체가 %d쪽이면 아무것도 그리지 않는다', (totalPages) => {
  const { container } = render(<Pages page={1} totalPages={totalPages} onPage={vi.fn()} />)
  expect(container.innerHTML).toBe('')
})
