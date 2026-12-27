import { act, cleanup, fireEvent, render, renderHook, screen } from '@testing-library/react'
import { afterEach, expect, test, vi } from 'vitest'
import { FAV_MAX, setFavorites, toggleFavorite, useFavorites } from './favorites.ts'
import { MarketFilter } from './MarketFilter.tsx'
import { StarButton } from './StarButton.tsx'
import { Toast } from './Toast.tsx'

afterEach(() => {
  cleanup()
  vi.restoreAllMocks()
  localStorage.clear()
})

const save = (value: string) => localStorage.setItem('ml.fav', value)
const saved = () => JSON.parse(localStorage.getItem('ml.fav') ?? '[]') as unknown
const star = () => screen.getByRole('button', { name: '달빛중공업 관심 종목' })

test('별을 누르면 담기고 다시 누르면 빠진다', () => {
  render(<StarButton code="T00001" name="달빛중공업" />)
  // 키보드로 쓸 수 있도록 브라우저의 버튼이어야 한다. Enter와 Space는 브라우저가 click으로 바꾼다
  expect(star().tagName).toBe('BUTTON')
  expect(star().tabIndex).toBe(0)
  expect(star().getAttribute('aria-pressed')).toBe('false')

  fireEvent.click(star())
  expect(star().getAttribute('aria-pressed')).toBe('true')
  expect(saved()).toEqual(['T00001'])

  fireEvent.click(star())
  expect(star().getAttribute('aria-pressed')).toBe('false')
  expect(saved()).toEqual([])
})

test('100개가 차면 더 담기지 않고 안내한다. 볼 수 없는 종목도 개수에 든다', () => {
  expect(FAV_MAX).toBe(100)
  // 모두 어느 응답에도 없는 종목코드다
  const codes = Array.from({ length: 100 }, (_, i) => `GONE${i}`)
  const { result } = renderHook(() => useFavorites())
  render(
    <>
      <StarButton code="T00001" name="달빛중공업" />
      <Toast />
    </>,
  )

  act(() => setFavorites(codes.slice(1)))
  let outcome = ''
  act(() => {
    outcome = toggleFavorite(codes[0])
  })
  expect(outcome).toBe('added')
  expect(result.current).toHaveLength(100)

  fireEvent.click(star())
  expect(star().getAttribute('aria-pressed')).toBe('false')
  expect(screen.getByRole('status').textContent).toContain('관심 종목은 100개까지 담을 수 있습니다.')
  expect(toggleFavorite('T00001')).toBe('full')
  expect(result.current).toHaveLength(100)
  expect(result.current).not.toContain('T00001')

  act(() => {
    outcome = toggleFavorite(codes[0])
  })
  expect(outcome).toBe('removed')
  expect(result.current).toHaveLength(99)
})

test.each<[string, string[]]>([
  ['{깨진 값', []],
  ['{"T00001":true}', []],
  ['"T00001"', []],
  ['null', []],
  ['["T00001",1,null,["T00021"]]', ['T00001']],
])('저장값이 %s이면 읽을 수 있는 종목만 남고, 새로 담을 수 있다', (value, expected) => {
  save(value)
  const { result } = renderHook(() => useFavorites())
  expect(result.current).toEqual(expected)

  act(() => void toggleFavorite('T00013'))
  expect(result.current).toEqual([...expected, 'T00013'])
  expect(saved()).toEqual([...expected, 'T00013'])
})

test('두 탭에서 서로 다른 종목을 담으면 둘 다 남는다', () => {
  const { result } = renderHook(() => useFavorites())
  expect(result.current).toEqual([])

  // 다른 탭이 담았지만 storage 이벤트는 아직 오지 않았다
  save('["T00001"]')
  act(() => void toggleFavorite('T00013'))

  expect(saved()).toEqual(['T00001', 'T00013'])
  expect(result.current).toEqual(['T00001', 'T00013'])
})

test('다른 탭에서 바꾼 관심 종목이 바로 보인다', () => {
  render(<StarButton code="T00001" name="달빛중공업" />)

  save('["T00001"]')
  fireEvent(window, new StorageEvent('storage', { key: 'ml.fav', newValue: '["T00001"]' }))
  expect(star().getAttribute('aria-pressed')).toBe('true')

  // 저장소를 통째로 비우면 key가 null로 온다
  localStorage.clear()
  fireEvent(window, new StorageEvent('storage', { key: null }))
  expect(star().getAttribute('aria-pressed')).toBe('false')
})

test('localStorage가 막혀 있어도 부품이 그려지고, 눌러도 오류가 나지 않는다', () => {
  vi.spyOn(window, 'localStorage', 'get').mockImplementation(() => {
    throw new DOMException('막힘', 'SecurityError')
  })
  render(
    <>
      <MarketFilter />
      <StarButton code="T00001" name="달빛중공업" />
    </>,
  )

  fireEvent.click(screen.getByRole('button', { name: '코스닥' }))
  fireEvent.click(star())
  expect(() => toggleFavorite('T00013')).not.toThrow()
  expect(star()).toBeTruthy()
})
