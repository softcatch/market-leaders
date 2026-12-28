import { cleanup, fireEvent, render, screen } from '@testing-library/react'
import { afterEach, expect, test, vi } from 'vitest'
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
