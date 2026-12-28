import { cleanup, fireEvent, render, screen, within } from '@testing-library/react'
import { afterEach, expect, test } from 'vitest'
import { useMarket } from './market.ts'
import { MarketFilter } from './MarketFilter.tsx'

afterEach(() => {
  cleanup()
  localStorage.clear()
})

// 같은 화면의 목록을 대신한다. 필터가 바꾼 값을 따로 받아 본다
function List() {
  return <output>{useMarket()[0]}</output>
}

const renderFilter = () =>
  render(
    <>
      <MarketFilter />
      <List />
    </>,
  )

const buttons = () =>
  within(screen.getByRole('group', { name: '시장' }))
    .getAllByRole('button')
    .map((button) => [button.textContent, button.getAttribute('aria-pressed')])

const chosen = (name: string) =>
  ['전체', '코스피', '코스닥'].map((label) => [label, String(label === name)])

test('코스닥을 고르면 목록에도 전해지고, 다시 그려도 유지된다', () => {
  const { unmount } = renderFilter()
  expect(buttons()).toEqual(chosen('전체'))

  fireEvent.click(screen.getByRole('button', { name: '코스닥' }))
  expect(buttons()).toEqual(chosen('코스닥'))
  expect(screen.getByRole('status').textContent).toBe('KOSDAQ')
  expect(localStorage.getItem('ml.market')).toBe('"KOSDAQ"')

  unmount()
  renderFilter()
  expect(buttons()).toEqual(chosen('코스닥'))
})

test.each(['"NASDAQ"', '{깨진 값', 'null'])('저장된 시장이 %s이면 전체로 시작한다', (saved) => {
  localStorage.setItem('ml.market', saved)
  renderFilter()

  expect(buttons()).toEqual(chosen('전체'))
  expect(screen.getByRole('status').textContent).toBe('ALL')
})
