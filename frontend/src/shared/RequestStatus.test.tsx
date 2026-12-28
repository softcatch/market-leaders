import { act, cleanup, fireEvent, render, screen } from '@testing-library/react'
import { useState } from 'react'
import { afterEach, describe, expect, test, vi } from 'vitest'
import { Loading, LoadError, SearchError, StockUnavailable } from './RequestStatus.tsx'

// Vitest는 import한 CSS를 비우므로 파일을 직접 읽는다
const { readFileSync } = await vi.importActual<{ readFileSync: (path: string, encoding: string) => string }>('node:fs')
const styles = readFileSync('src/app/tokens.css', 'utf8')
const sources = import.meta.glob<string>(
  ['/src/**/*.{ts,tsx}', '!/src/**/*.test.*', '!/src/shared/api/mock.ts'],
  { query: '?raw', import: 'default', eager: true },
)

afterEach(() => {
  cleanup()
  vi.restoreAllMocks()
  document.head.replaceChildren()
})

const applyStyles = () => {
  const style = document.createElement('style')
  style.textContent = styles
  document.head.append(style)
}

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

test.each([
  ['불러오는 중', () => <Loading />],
  ['실패', () => <LoadError onRetry={() => {}} />],
  ['볼 수 없는 종목', () => <StockUnavailable />],
])('%s 표시는 시안의 빈 값 상자 모양이다', (_, element) => {
  applyStyles()
  const { container } = render(element())

  const box = container.querySelector('.none')
  if (!box) throw new Error('.none 상자가 없다')
  expect(box.textContent).toBe(container.textContent)
  const { paddingTop, paddingBottom, textAlign } = getComputedStyle(box)
  expect({ paddingTop, paddingBottom, textAlign }).toEqual({
    paddingTop: '48px', paddingBottom: '48px', textAlign: 'center',
  })
})

test.each([
  ['실패', () => <LoadError onRetry={() => {}} />],
  // 검색 실패는 결과 목록 자리 안에 놓인다
  ['검색 실패', () => <div className="hits"><SearchError onRetry={() => {}} /></div>],
])('%s의 "다시 시도"는 밑줄 글자 버튼이다', (_, element) => {
  applyStyles()
  render(element())
  expect(getComputedStyle(screen.getByRole('button', { name: '다시 시도' })).textDecoration).toContain('underline')
})

test.each([
  '불러오는 중입니다',
  '데이터를 불러오지 못했습니다',
  '검색하지 못했습니다',
  '볼 수 없는 종목입니다',
  '다시 시도',
])('"%s"는 공통 부품 한 곳에만 적혀 있다', (text) => {
  const files = Object.entries(sources)
    .filter(([, code]) => code.replace(/\/\*[\s\S]*?\*\/|\/\/.*/g, '').includes(text))
    .map(([path]) => path)
  expect(files).toEqual(['/src/shared/RequestStatus.tsx'])
})

const retryButton = () => screen.getByRole('button', { name: '다시 시도' })

// 누르거나 자동으로 다시 받으면 불러오는 중으로 바뀌는 화면
function Page() {
  const [failed, setFailed] = useState(true)
  const refetch = () => setFailed(false)
  return (
    <>
      <button type="button" onClick={refetch}>
        자동으로 다시 받기
      </button>
      <input aria-label="머리의 입력 칸" />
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
describe.each([false, true])('LoadError의 초점(StrictMode %s)', (reactStrictMode) => {
  test.each([
    ['누르면', () => fireEvent.click(retryButton())],
    ['누르지 않고 자동으로 다시 받으면', refetch],
  ])('초점이 있는 "다시 시도"를 %s 스크롤 없이 main으로 옮긴다', (_, disappear) => {
    render(<Page />, { reactStrictMode })
    act(() => retryButton().focus())
    const focus = vi.spyOn(HTMLElement.prototype, 'focus')

    disappear()
    expect(screen.queryByRole('alert')).toBeNull()
    expect(document.activeElement).toBe(screen.getByRole('main'))
    // jsdom은 스크롤하지 않으므로 스크롤을 막는 값으로 불렀는지 본다
    expect(focus.mock.calls.length).toBeGreaterThan(0)
    for (const [options] of focus.mock.calls) expect(options?.preventScroll).toBe(true)
  })

  test.each(['머리의 입력 칸', '본문의 입력 칸', null])('초점이 다른 곳(%s)에 있으면 나타나고 사라져도 그대로다', (label) => {
    render(<Page />, { reactStrictMode })
    expect(document.activeElement).toBe(document.body)
    const place = label ? screen.getByLabelText(label) : document.body
    if (label) act(() => place.focus())

    refetch()
    expect(screen.queryByRole('alert')).toBeNull()
    expect(document.activeElement).toBe(place)
  })

  test('다른 LoadError의 버튼에 초점이 있으면 그대로다', () => {
    const errors = (keys: string[]) => (
      <main tabIndex={-1}>
        {keys.map((key) => (
          <LoadError key={key} onRetry={() => {}} />
        ))}
      </main>
    )
    const { rerender } = render(errors(['a', 'b']), { reactStrictMode })
    const other = screen.getAllByRole('button')[1]
    act(() => other.focus())

    rerender(errors(['b']))
    expect(document.activeElement).toBe(other)
  })

  test('사라지지 않고 다시 그려지면 버튼의 초점이 그대로다', () => {
    const error = () => (
      <main tabIndex={-1}>
        <LoadError onRetry={() => {}} />
      </main>
    )
    const { rerender } = render(error(), { reactStrictMode })
    const button = retryButton()
    act(() => button.focus())
    const focus = vi.spyOn(HTMLElement.prototype, 'focus')

    rerender(error())
    expect(document.activeElement).toBe(button)
    // 옮겼다가 돌아와도 화면 낭독기가 다시 읽을 수 있으므로 한 번도 옮기지 않아야 한다
    expect(focus).not.toHaveBeenCalled()
  })

  test('main이 없는 곳에서 사라져도 오류가 나지 않는다', () => {
    const { rerender } = render(<LoadError onRetry={() => {}} />, { reactStrictMode })
    act(() => retryButton().focus())
    expect(() => rerender(<Loading />)).not.toThrow()
    expect(screen.getByRole('status')).toBeTruthy()
  })
})
