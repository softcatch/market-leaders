import { cleanup, fireEvent, render, screen } from '@testing-library/react'
import { afterEach, expect, test, vi } from 'vitest'
import { Pages } from './Pages.tsx'

afterEach(cleanup)

const button = (name: string) => screen.getByRole<HTMLButtonElement>('button', { name })

test('누른 페이지를 알리고, 지금 페이지를 표시하며, 양 끝에서는 이전과 다음이 비활성이다', () => {
  const onPage = vi.fn()
  const { container, rerender } = render(<Pages page={2} totalPages={3} onPage={onPage} />)
  for (const name of ['이전', '다음', '3']) fireEvent.click(button(name))
  expect(onPage.mock.calls).toEqual([[1], [3], [3]])
  expect(button('2').getAttribute('aria-current')).toBe('page')
  rerender(<Pages page={1} totalPages={3} onPage={onPage} />)
  expect([button('이전').disabled, button('다음').disabled]).toEqual([true, false])
  rerender(<Pages page={3} totalPages={3} onPage={onPage} />)
  expect([button('이전').disabled, button('다음').disabled]).toEqual([false, true])
  rerender(<Pages page={1} totalPages={1} onPage={onPage} />)
  expect(container.innerHTML).toBe('')
})

test('7쪽이 넘으면 첫 쪽, 마지막 쪽, 지금 쪽과 앞뒤 한 쪽만 보인다', () => {
  const { container } = render(<Pages page={5} totalPages={10} onPage={vi.fn()} />)
  expect(container.textContent).toBe('이전1…456…10다음')
})
