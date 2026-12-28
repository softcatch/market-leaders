import { act, cleanup, fireEvent, render, screen } from '@testing-library/react'
import { useState } from 'react'
import { afterEach, expect, test, vi } from 'vitest'
import { Loading, LoadError, SearchError, StockUnavailable } from './RequestStatus.tsx'

afterEach(() => {
  cleanup()
  vi.restoreAllMocks()
})

test('불러오는 중과 볼 수 없는 종목은 문구만 보여주고 "다시 시도"가 없다', () => {
  const { container, rerender } = render(<Loading />)
  expect(container.textContent).toBe('불러오는 중입니다.')
  expect(screen.getByRole('status')).toBeTruthy()
  expect(screen.queryByRole('button')).toBeNull()

  rerender(<StockUnavailable />)
  expect(container.textContent).toBe('볼 수 없는 종목입니다.')
  expect(screen.getByRole('status')).toBeTruthy()
  expect(screen.queryByRole('button')).toBeNull()
})

test.each([
  ['실패', LoadError, '데이터를 불러오지 못했습니다.'],
  ['검색 실패', SearchError, '검색하지 못했습니다.'],
])('%s는 문구를 알리고, 키보드로 갈 수 있는 "다시 시도"를 누르면 화면에 알린다', (_, Component, message) => {
  const onRetry = vi.fn()
  render(<Component onRetry={onRetry} />)

  expect(screen.getByRole('alert').textContent).toContain(message)
  expect(screen.getByText(message, { exact: false })).toBeTruthy()
  // 기본 버튼은 Tab으로 갈 수 있고 Enter와 Space가 click이 된다
  const button = screen.getByRole<HTMLButtonElement>('button', { name: '다시 시도' })
  expect(button.tagName).toBe('BUTTON')
  expect(button.tabIndex).toBe(0)
  expect(button.disabled).toBe(false)

  expect(onRetry).not.toHaveBeenCalled()
  fireEvent.click(button)
  expect(onRetry).toHaveBeenCalledTimes(1)
})

const retryButton = () => screen.getByRole('button', { name: '다시 시도' })

// 자동으로 다시 받으면 불러오는 중으로 바뀌는 화면
function Page() {
  const [failed, setFailed] = useState(true)
  const refetch = () => setFailed(false)
  return (
    <>
      <button type="button" onClick={refetch}>
        자동으로 다시 받기
      </button>
      <main tabIndex={-1}>
        <input aria-label="본문의 입력 칸" />
        {failed ? <LoadError onRetry={refetch} /> : <Loading />}
      </main>
    </>
  )
}

// fireEvent.click은 초점을 옮기지 않으므로 초점과 상관없이 다시 받은 것과 같다
const refetch = () => fireEvent.click(screen.getByText('자동으로 다시 받기'))

// 개발 화면은 StrictMode라 effect가 두 번 실행된다
test('초점이 있는 "다시 시도"가 사라지면 스크롤 없이 main으로 옮긴다', () => {
  render(<Page />, { reactStrictMode: true })
  act(() => retryButton().focus())
  const focus = vi.spyOn(HTMLElement.prototype, 'focus')

  refetch()
  expect(screen.queryByRole('alert')).toBeNull()
  expect(document.activeElement).toBe(screen.getByRole('main'))
  // jsdom은 스크롤하지 않으므로 스크롤을 막는 값으로 불렀는지 본다
  expect(focus.mock.calls.length).toBeGreaterThan(0)
  for (const [options] of focus.mock.calls) expect(options?.preventScroll).toBe(true)
})

test('초점이 본문의 다른 곳에 있으면 나타나고 사라져도 그대로다', () => {
  render(<Page />, { reactStrictMode: true })
  expect(document.activeElement).toBe(document.body)
  const place = screen.getByLabelText('본문의 입력 칸')
  act(() => place.focus())

  refetch()
  expect(screen.queryByRole('alert')).toBeNull()
  expect(document.activeElement).toBe(place)
})

test('사라지지 않고 다시 그려지면 버튼의 초점이 그대로다', () => {
  const error = () => (
    <main tabIndex={-1}>
      <LoadError onRetry={() => {}} />
    </main>
  )
  const { rerender } = render(error(), { reactStrictMode: true })
  const button = retryButton()
  act(() => button.focus())
  const focus = vi.spyOn(HTMLElement.prototype, 'focus')

  rerender(error())
  expect(document.activeElement).toBe(button)
  // 옮겼다가 돌아와도 화면 낭독기가 다시 읽을 수 있으므로 한 번도 옮기지 않아야 한다
  expect(focus).not.toHaveBeenCalled()
})
