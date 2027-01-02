import { act, cleanup, fireEvent, render, screen, within } from '@testing-library/react'
import type { ComponentProps } from 'react'
import { MemoryRouter } from 'react-router'
import { afterEach, expect, test, vi } from 'vitest'
import type { StockListItem } from './api/types.ts'
import { StockTable } from './StockTable.tsx'
import { save } from './storage.ts'

afterEach(() => {
  cleanup()
  save('ml.fav', [])
  localStorage.clear()
})

// 모두 지어낸 값이다
const stock: StockListItem = {
  code: 'T00001', name: '달빛중공업', market: 'KOSPI', sector: { id: 7, name: '조선' }, closePrice: 52300,
  changeRate: 4.6, rs: 97, isDelisted: false, volumeRatio: 2.34, volume: 1840000, tradingValue: 94760000000,
  marketCap: 2092000000000, isNewHigh: false, highGapPct: 3.4,
}
const table = (props: Partial<ComponentProps<typeof StockTable>> = {}, url = '/') => (
  <MemoryRouter initialEntries={[url]}>
    <StockTable stocks={[stock]} sort={{ key: 'rs', dir: 'desc' }} onSort={vi.fn()} empty="없음" {...props} />
  </MemoryRouter>
)
const header = (name: string) => screen.getByRole('columnheader', { name })
// 꺼 둔 열은 휴대폰에서 쓸 수 있게 DOM에 두고 off로 표시한다. PC 폭에서만 table.css가 숨긴다
const shownColumns = () =>
  screen.getAllByRole('columnheader').filter((th) => !th.classList.contains('off'))
    .map((th) => th.textContent!.replace(/[▴▾]/, '')).filter((name) => name !== '관심')
const DEFAULT_COLUMNS = ['종목', '산업군', '현재가', '등락률', 'RS', '신고가까지']
const columnsButton = () => screen.getByRole('button', { name: '열 선택' })
const toggle = (...names: string[]) => {
  if (columnsButton().getAttribute('aria-expanded') !== 'true') fireEvent.click(columnsButton())
  for (const name of names) fireEvent.click(screen.getByRole('checkbox', { name: new RegExp(`^${name}`) }))
}

test('열 제목과 정렬 메뉴는 고른 기준과 방향을 알리고, aria-sort는 지금 정렬을 나타낸다', () => {
  const onSort = vi.fn()
  const { rerender } = render(table({ onSort }))
  expect(header('RS').getAttribute('aria-sort')).toBe('descending')
  fireEvent.click(within(header('RS')).getByRole('button'))
  fireEvent.click(within(header('종목')).getByRole('button'))
  const { value } = screen.getByRole<HTMLOptionElement>('option', { name: '평균 대비 거래량' })
  fireEvent.change(screen.getByRole('combobox', { name: '정렬' }), { target: { value } })
  fireEvent.click(screen.getByRole('button', { name: '높은 순' }))
  expect(onSort.mock.calls.map(([sort]) => sort)).toEqual([
    { key: 'rs', dir: 'asc' }, { key: 'name', dir: 'asc' }, { key: 'volumeRatio', dir: 'desc' }, { key: 'rs', dir: 'asc' },
  ])
  rerender(table({ sort: { key: 'name', dir: 'asc' } }))
  expect(header('종목').getAttribute('aria-sort')).toBe('ascending')
  expect(header('RS').hasAttribute('aria-sort')).toBe(false)
  expect(screen.getByRole<HTMLSelectElement>('combobox', { name: '정렬' }).selectedOptions[0].textContent).toBe('이름')
})

test('시장은 종목명과 같은 칸에 한 번만 보이고, 열 제목과 정렬 목록에는 없다', () => {
  render(table())
  const nameCell = screen.getByRole('link', { name: '달빛중공업' }).closest('td')
  expect(screen.getAllByText('코스피').map((badge) => badge.closest('td'))).toEqual([nameCell])
  expect(screen.queryByRole('columnheader', { name: '시장' })).toBeNull()
  expect(screen.queryByRole('option', { name: '시장' })).toBeNull()
})

test('받은 순서를 바꾸지 않는다', () => {
  render(table({ stocks: [3, 99, 50].map((rs) => ({ ...stock, code: `T${rs}`, name: `종목${rs}`, rs })) }))
  expect(screen.getAllByRole('link', { name: /^종목/ }).map((a) => a.textContent)).toEqual(['종목3', '종목99', '종목50'])
})

test('산업군 열을 빼면 보조 줄과 열 선택에도 산업군이 없고, 거기서 열을 바꿔도 다른 화면의 산업군은 켜져 있다', () => {
  const { container, rerender } = render(table({ sector: false }))
  toggle('거래대금')
  expect(screen.getAllByRole('checkbox')).toHaveLength(5)
  expect(container.textContent).not.toMatch(/산업군|조선/)
  rerender(table())
  expect(shownColumns()).toEqual([...DEFAULT_COLUMNS, '거래대금'])
})

test('열 선택으로 여섯 열을 켜고 끄면 머리글과 칸이 함께 바뀌고, 다시 열어도 그대로다', () => {
  const { unmount } = render(table())
  expect(shownColumns()).toEqual(DEFAULT_COLUMNS)
  toggle('시가총액', '평균 대비 거래량', '거래량', '거래대금', '등락률', '산업군')
  unmount()
  render(table())
  expect(shownColumns()).toEqual(['종목', '현재가', 'RS', '신고가까지', '거래대금', '거래량', '평균 대비 거래량', '시가총액'])
  const off = (cells: Iterable<Element>) => [...cells].map((cell) => cell.classList.contains('off'))
  const [head, body] = screen.getAllByRole<HTMLTableRowElement>('row')
  expect(off(body.cells)).toEqual(off(head.cells))
  toggle('거래량')
  expect(shownColumns()).not.toContain('거래량')
})

test.each(['{', 'null', '{"sector":true}', '"sector"'])('저장된 열이 %s처럼 깨졌으면 처음 열을 보여준다', (saved) => {
  localStorage.setItem('ml.cols', saved)
  render(table())
  expect(shownColumns()).toEqual(DEFAULT_COLUMNS)
})

test('꺼 둔 열은 그 기준으로 정렬하는 동안만 보인다', () => {
  const { rerender } = render(table({ sort: { key: 'volume', dir: 'desc' } }))
  expect(shownColumns()).toEqual([...DEFAULT_COLUMNS, '거래량'])
  toggle()
  const checkbox = screen.getByRole<HTMLInputElement>('checkbox', { name: /^거래량/ })
  expect(checkbox.checked).toBe(false)
  expect(checkbox.closest('label')!.textContent).toContain('정렬 중이라 보입니다')
  rerender(table())
  expect(shownColumns()).toEqual(DEFAULT_COLUMNS)
})

test('열 선택은 고르는 동안 열려 있고, 바깥을 누르거나 Escape로 닫으며, Escape는 초점을 단추로 돌린다', () => {
  render(table())
  const expanded = () => columnsButton().getAttribute('aria-expanded')
  expect(expanded()).toBe('false')
  toggle('거래대금')
  expect(expanded()).toBe('true')
  fireEvent.pointerDown(document.body)
  expect(expanded()).toBe('false')
  toggle()
  act(() => screen.getByRole('checkbox', { name: '거래대금' }).focus())
  fireEvent.keyDown(document.activeElement!, { key: 'Escape' })
  expect(expanded()).toBe('false')
  expect(document.activeElement).toBe(columnsButton())
})

test('신규 상장, 신고가, 상장폐지와 없는 값의 "-"를 표시하고, 상장폐지된 줄에는 링크와 별이 없다', () => {
  const stocks = [
    { ...stock, code: 'A', rs: 1 },
    { ...stock, code: 'B', isNewHigh: true, highGapPct: 0 },
    { ...stock, code: 'C', changeRate: null, rs: null, volumeRatio: null, isNewHigh: null, highGapPct: null, isDelisted: true },
  ]
  render(table({ stocks }))
  const rows = screen.getAllByRole('row').slice(1)
  // 신고가는 이름 옆(휴대폰)과 신고가까지 칸(PC)에 있고 폭에 따라 하나만 보인다
  expect(rows.map((row) => row.textContent?.match(/신고가|신규 상장|상장폐지/g) ?? [])).toEqual([
    [], ['신고가', '신고가'], ['신규 상장', '상장폐지'],
  ])
  expect(rows.map((row) => row.querySelectorAll('a, button, [tabindex]').length > 0)).toEqual([true, true, false])
  expect(within(rows[2]).getAllByText('조선')).toHaveLength(2)
  expect(rows.map((row) => row.textContent!.includes('0.0%'))).toEqual([false, true, false])
  // 등락률(열과 휴대폰 보조 줄), RS, 신고가까지, 평균 대비 거래량
  expect(within(rows[2]).getAllByText('-')).toHaveLength(5)
})

test('별로 빼면 뺀 종목을 화면에 전달하고, 담을 때는 전달하지 않는다', () => {
  const onRemoved = vi.fn()
  render(table({ onRemoved }))
  const star = screen.getByRole('button', { name: '달빛중공업 관심 종목' })
  fireEvent.click(star)
  expect(onRemoved).not.toHaveBeenCalled()
  fireEvent.click(star)
  expect(onRemoved.mock.calls).toEqual([['T00001']])
})

test('종목과 산업군 링크는 주소의 date만 잇고, 산업군이 없으면 링크 없는 "미정"이다', () => {
  const stocks = [stock, { ...stock, code: 'T00002', sector: null }]
  render(table({ stocks }, '/stocks?date=2026-03-13&page=2'))
  expect(screen.getAllByRole('link').map((a) => a.getAttribute('href'))).toEqual([
    '/stocks/T00001?date=2026-03-13', '/sectors/7?date=2026-03-13', '/stocks/T00002?date=2026-03-13',
  ])
  // 산업군 열과 휴대폰 보조 줄
  expect(screen.getAllByText('미정')).toHaveLength(2)
})

test('0건이면 화면이 정한 문구가 보인다', () => {
  render(table({ stocks: [], empty: '조건에 맞는 종목이 없습니다.' }))
  expect(screen.getByText('조건에 맞는 종목이 없습니다.')).toBeTruthy()
})

// 정렬한 요청이 실패하면 화면이 표를 오류 문구로 바꾼다
test('열 제목의 초점은 다시 정렬해도 그대로이고, 표가 사라지면 main으로 옮긴다', () => {
  const page = (dir?: 'asc' | 'desc') => (
    <main tabIndex={-1}>{dir ? table({ sort: { key: 'rs', dir } }) : '데이터를 불러오지 못했습니다.'}</main>
  )
  const { rerender } = render(page('desc'), { reactStrictMode: true })
  const button = within(header('RS')).getByRole('button')
  act(() => button.focus())
  rerender(page('asc'))
  expect(document.activeElement).toBe(button)
  rerender(page())
  expect(document.activeElement).toBe(screen.getByRole('main'))
})
