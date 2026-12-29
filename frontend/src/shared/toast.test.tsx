import { act, cleanup, fireEvent, render, renderHook, screen } from '@testing-library/react'
import { afterEach, beforeEach, expect, test, vi } from 'vitest'
import { setFavorites, toggleFavorite, useFavorites } from './favorites.ts'
import { Toast } from './Toast.tsx'
import { showToast } from './toast.ts'

beforeEach(() => {
  vi.useFakeTimers()
})

afterEach(() => {
  pass(6000)
  cleanup()
  vi.useRealTimers()
  localStorage.clear()
})

const pass = (ms: number) => act(() => void vi.advanceTimersByTime(ms))
const undoButton = () => screen.queryByRole('button', { name: '취소' })

// 관심 종목 하나를 빼고 취소할 수 있는 안내를 띄운다
const removeWithUndo = () => {
  const favorites = renderHook(() => useFavorites()).result
  render(<Toast />)
  act(() => setFavorites(['T00001', 'T00013']))
  act(() => {
    const before = favorites.current
    toggleFavorite('T00001')
    showToast('관심 종목에서 뺐습니다: 달빛중공업', () => setFavorites(before))
  })
  expect(favorites.current).toEqual(['T00013'])
  expect(screen.getByRole('status').textContent).toContain('관심 종목에서 뺐습니다: 달빛중공업')
  return favorites
}

test('6초 안에 취소하면 되돌아가고 안내가 사라진다', () => {
  const favorites = removeWithUndo()

  pass(5999)
  fireEvent.click(screen.getByRole('button', { name: '취소' }))

  expect(favorites.current).toEqual(['T00001', 'T00013'])
  expect(screen.queryByText(/뺐습니다/)).toBeNull()
  expect(undoButton()).toBeNull()
})

test('새 안내는 앞 안내를 대신하고 6초를 새로 센다', () => {
  removeWithUndo()

  pass(4000)
  act(() => showToast('새 안내'))
  expect(screen.getByRole('status').textContent).toBe('새 안내')
  expect(undoButton()).toBeNull()

  pass(5999)
  expect(screen.getByText('새 안내')).toBeTruthy()
  pass(1)
  expect(screen.queryByText('새 안내')).toBeNull()
})

test('취소가 새 안내를 띄우면 그 안내가 남는다', () => {
  render(<Toast />)
  act(() => showToast('앞 안내', () => showToast('새 안내')))

  fireEvent.click(screen.getByRole('button', { name: '취소' }))

  expect(screen.getByRole('status').textContent).toBe('새 안내')
  expect(undoButton()).toBeNull()
})

test('초점이 있는 "취소"가 사라지면 main으로 옮기고, 초점이 다른 곳에 있으면 그대로 둔다', () => {
  render(
    <>
      <button type="button">다른 버튼</button>
      <main tabIndex={-1} />
      <Toast />
    </>,
  )
  const other = screen.getByRole('button', { name: '다른 버튼' })
  const press = (focused: () => HTMLElement) => {
    act(() => showToast('안내', () => {}))
    act(() => focused().focus())
    fireEvent.click(undoButton()!)
    expect(undoButton()).toBeNull()
  }

  press(() => undoButton()!)
  expect(document.activeElement).toBe(screen.getByRole('main'))
  press(() => other)
  expect(document.activeElement).toBe(other)
})
