import { cleanup, render, screen } from '@testing-library/react'
import { afterEach, expect, test } from 'vitest'
import { MarketBadge } from './MarketBadge.tsx'
import { NewListing } from './NewListing.tsx'
import { StockMark } from './StockMark.tsx'

afterEach(cleanup)

test('시장 배지는 글자로 시장을 알려준다', () => {
  render(
    <>
      <MarketBadge market="KOSPI" />
      <MarketBadge market="KOSDAQ" />
    </>,
  )
  expect(screen.getByText('코스피')).toBeTruthy()
  expect(screen.getByText('코스닥')).toBeTruthy()
})

test('종목 아이콘은 이름 첫 글자이고 화면 낭독기는 읽지 않는다', () => {
  render(<StockMark name="달빛중공업" />)
  expect(screen.getByText('달').getAttribute('aria-hidden')).toBe('true')
})

test('RS가 null일 때만 "신규 상장"을 붙인다', () => {
  const { container, rerender } = render(<NewListing rs={null} />)
  expect(container.textContent).toBe('신규 상장')

  for (const rs of [1, 99]) {
    rerender(<NewListing rs={rs} />)
    expect(container.innerHTML, String(rs)).toBe('')
  }
})
