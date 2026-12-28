import { cleanup, fireEvent, render, screen, within } from '@testing-library/react'
import type { ComponentProps } from 'react'
import { MemoryRouter } from 'react-router'
import { afterEach, expect, test, vi } from 'vitest'
import type { StockListItem, StockSort } from './api/types.ts'
import { StockTable } from './StockTable.tsx'
import { save } from './storage.ts'

afterEach(() => {
  cleanup()
  document.head.replaceChildren()
  save('ml.fav', [])
  localStorage.clear()
})

// 모두 지어낸 값이다
const stock: StockListItem = {
  code: 'T00001', name: '달빛중공업', market: 'KOSPI', sector: { id: 7, name: '조선' }, closePrice: 52300,
  changeRate: 4.6, rs: 97, isDelisted: false, volumeRatio: 2.34, volume: 1840000, tradingValue: 94760000000,
  marketCap: 2092000000000, isNewHigh: false,
}

type Props = Partial<ComponentProps<typeof StockTable>>
const table = (props: Props = {}, url = '/') => (
  <MemoryRouter initialEntries={[url]}>
    <StockTable stocks={[stock]} sort={{ key: 'rs', dir: 'desc' }} onSort={vi.fn()} empty="없음" {...props} />
  </MemoryRouter>
)
const show = (values: Partial<StockListItem>) => render(table({ stocks: [{ ...stock, ...values }] })).container
const header = (name: string) => screen.getByRole('columnheader', { name })
const headerButton = (name: string) => within(header(name)).getByRole('button')
// 열 제목으로 그 열의 칸을 찾는다
const cell = (name: string) => {
  const headers = screen.getAllByRole('columnheader')
  return within(screen.getAllByRole('row')[1]).getAllByRole('cell')[headers.indexOf(header(name))]
}

// vitest는 import한 CSS를 비우므로 파일을 직접 읽는다
const { readFileSync } = await vi.importActual<{ readFileSync: (path: string, encoding: 'utf8') => string }>('node:fs')
const css = Object.keys(import.meta.glob('/src/**/*.css')).map((path) => readFileSync(`.${path}`, 'utf8')).join('\n')

// jsdom은 화면 너비를 모르므로 390px에서는 @media 안의 규칙을 꺼내 적용한다
const applyCss = (phone: boolean) => {
  const style = document.head.appendChild(document.createElement('style'))
  style.textContent = css.replace(/@import[^\n]*/g, '')
  const rules = [...style.sheet!.cssRules].flatMap((rule) =>
    rule instanceof CSSMediaRule ? (phone ? [...rule.cssRules] : []) : [rule],
  )
  style.textContent = rules.map((rule) => rule.cssText).join('\n')
}

const COLUMNS: [string, StockSort, 'asc' | 'desc'][] = [
  ['종목', 'name', 'asc'],
  ['시장', 'market', 'asc'],
  ['산업군', 'sector', 'asc'],
  ['현재가', 'closePrice', 'desc'],
  ['등락률', 'changeRate', 'desc'],
  ['RS', 'rs', 'desc'],
  ['거래대금', 'tradingValue', 'desc'],
  ['거래량', 'volume', 'desc'],
  ['거래량 배율', 'volumeRatio', 'desc'],
  ['시가총액', 'marketCap', 'desc'],
]

test.each(COLUMNS)('%s 열 제목을 누르면 정렬 기준이, 다시 누르면 방향이 바뀐다', (label, key, dir) => {
  const onSort = vi.fn()
  const other = key === 'rs' ? 'name' : 'rs'
  const { container, rerender } = render(table({ onSort, sort: { key: other, dir: 'desc' } }))
  headerButton(label).focus()
  fireEvent.click(headerButton(label))
  expect(onSort).toHaveBeenLastCalledWith({ key, dir })

  const opposite = dir === 'asc' ? 'desc' : 'asc'
  for (const [now, next] of [[dir, opposite], [opposite, dir]] as const) {
    rerender(table({ onSort, sort: { key, dir: now } }))
    expect(header(label).getAttribute('aria-sort')).toBe(now === 'asc' ? 'ascending' : 'descending')
    expect(container.querySelectorAll('[aria-sort]')).toHaveLength(1)
    // 키보드로 이어서 누를 수 있도록 초점이 남는다
    expect(document.activeElement).toBe(headerButton(label))
    fireEvent.click(headerButton(label))
    expect(onSort).toHaveBeenLastCalledWith({ key, dir: next })
  }
})

test('열은 관심부터 시가총액까지 시안의 순서다', () => {
  render(table())
  const names = screen.getAllByRole('columnheader').map((th) => th.textContent?.replace(/[▾▴]/, ''))
  expect(names).toEqual(['관심', ...COLUMNS.map(([label]) => label)])
})

test('정렬 메뉴에서 기준을 바꾸면 이름만 오름차순, 나머지는 내림차순이다', () => {
  const onSort = vi.fn()
  const { rerender } = render(table({ onSort }))
  const labels = screen.getAllByRole('option').map((option) => option.textContent)
  expect(labels).toEqual(['RS', '등락률', '거래대금', '거래량', '거래량 배율', '시가총액', '현재가', '이름'])

  for (const label of labels) {
    const key = COLUMNS.find(([name]) => name === (label === '이름' ? '종목' : label))![1]
    rerender(table({ onSort, sort: { key: key === 'rs' ? 'name' : 'rs', dir: 'desc' } }))
    const { value } = screen.getByRole<HTMLOptionElement>('option', { name: label! })
    fireEvent.change(screen.getByRole('combobox', { name: '정렬' }), { target: { value } })
    expect(onSort).toHaveBeenLastCalledWith({ key, dir: key === 'name' ? 'asc' : 'desc' })
  }
})

test.each<[StockSort, 'asc' | 'desc', string, string]>([
  ['rs', 'desc', '높은 순', 'RS'],
  ['rs', 'asc', '낮은 순', 'RS'],
  ['name', 'asc', '가나다순', '이름'],
  ['name', 'desc', '가나다 역순', '이름'],
])('정렬이 %s %s이면 메뉴의 방향 버튼은 "%s"이고, 누르면 방향만 바뀐다', (key, dir, text, label) => {
  const onSort = vi.fn()
  render(table({ onSort, sort: { key, dir } }))
  expect(screen.getByRole<HTMLSelectElement>('combobox').selectedOptions[0].textContent).toBe(label)
  fireEvent.click(screen.getByRole('button', { name: text }))
  expect(onSort.mock.calls).toEqual([[{ key, dir: dir === 'asc' ? 'desc' : 'asc' }]])
})

test('받은 순서를 바꾸지 않는다', () => {
  const stocks = [3, 99, 50].map((rs) => ({ ...stock, code: `T000${rs}`, name: `종목${rs}`, rs }))
  render(table({ stocks }))
  const names = screen.getAllByRole('link', { name: /^종목/ }).map((link) => link.textContent)
  expect(names).toEqual(['종목3', '종목99', '종목50'])
})

test('산업군은 열과 보조 줄에 보이고, 빼면 어디에도 없다', () => {
  const { container, rerender } = render(table())
  expect(cell('산업군').textContent).toBe('조선')
  expect(cell('종목').textContent).toContain('조선')

  rerender(table({ sector: false }))
  expect(container.textContent).not.toMatch(/산업군|조선/)
  expect(container.querySelector('a[href^="/sectors"]')).toBeNull()
  expect(cell('현재가').textContent).toContain('52,300')
})

test('숫자를 시안의 단위로 보여준다', () => {
  render(table())
  const shown = ['RS', '거래대금', '거래량', '거래량 배율', '시가총액'].map((name) => cell(name).textContent)
  expect(shown).toEqual(['97', '948억', '1,840,000', '2.3배', '2.1조'])
})

test('RS, 거래량 배율, 산업군이 없으면 "-"로 보인다', () => {
  show({ rs: null, volumeRatio: null, sector: null })
  for (const name of ['RS', '거래량 배율', '산업군']) expect(cell(name).textContent, name).toBe('-')
})

test.each([
  [4.6, '+4.60%', 'up'],
  [-3.17, '−3.17%', 'down'],
  [0.004, '0.00%', null],
  [-0.004, '0.00%', null],
])('등락률 %d은 등락률 열과 현재가의 보조 줄에 같은 부호와 색으로 보인다', (changeRate, text, color) => {
  show({ changeRate })
  for (const name of ['등락률', '현재가']) {
    const element = within(cell(name)).getByText(text)
    expect(element.closest('.up, .down')?.classList.contains(color ?? '') ?? null, name).toBe(color && true)
  }
})

test.each<[Partial<StockListItem>, string[]]>([
  [{ rs: 1 }, []],
  [{ rs: 99 }, []],
  [{ rs: null, isNewHigh: null }, ['신규 상장']],
  [{ isNewHigh: true }, ['신고가']],
  [{ isDelisted: true }, ['상장폐지']],
  [{ isDelisted: true, rs: null }, ['신규 상장', '상장폐지']],
])('%o이면 이름 옆 표시는 %o이다', (values, expected) => {
  show(values)
  expect(cell('종목').textContent?.match(/신고가|신규 상장|상장폐지/g) ?? []).toEqual(expected)
})

test('상장폐지된 줄만 흐리고, 누르거나 초점이 갈 곳이 없으며, 값은 그대로다', () => {
  const gone = { ...stock, code: 'T00377', name: '옛샘정수', isDelisted: true }
  const { container } = render(table({ stocks: [gone, stock] }))
  const [, goneRow, row] = screen.getAllByRole('row')
  expect([goneRow, row].map((tr) => tr.classList.contains('ended'))).toEqual([true, false])
  applyCss(false)
  // 시안 tokens.css의 tr.ended 색이다
  const gray = (tr: HTMLElement) => within(tr).getAllByRole('cell').map((td) => getComputedStyle(td).color === 'rgb(107, 114, 128)')
  expect(new Set(gray(goneRow))).toEqual(new Set([true]))
  expect(new Set(gray(row))).toEqual(new Set([false]))
  expect(container.querySelector('.endn')?.textContent).toBe('옛샘정수')
  expect(goneRow.querySelectorAll('a, button, [tabindex]')).toHaveLength(0)
  expect(row.querySelectorAll('a, button')).toHaveLength(3)
  expect(cell('RS').textContent).toBe('97')
  expect(cell('산업군').textContent).toBe('조선')
  expect(cell('현재가').textContent).toContain('52,300')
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

test.each([
  ['/', ''],
  ['/stocks?date=2026-03-13&page=2', '?date=2026-03-13'],
])('%s에서 종목과 산업군 링크는 date만 잇는다', (url, query) => {
  render(table({}, url))
  expect(screen.getByRole('link', { name: '달빛중공업' }).getAttribute('href')).toBe(`/stocks/T00001${query}`)
  expect(screen.getByRole('link', { name: '조선' }).getAttribute('href')).toBe(`/sectors/7${query}`)
})

test('0건이면 표와 정렬 메뉴 대신 화면이 정한 문구가 보인다', () => {
  const { container } = render(table({ stocks: [], empty: <b>조건에 맞는 종목이 없습니다.</b> }))
  expect(container.querySelector('.none b')?.textContent).toBe('조건에 맞는 종목이 없습니다.')
  expect(screen.queryByRole('table')).toBeNull()
  expect(screen.queryByRole('combobox')).toBeNull()
})

test.each<[StockSort, string]>([
  ['rs', 'RS'],
  ['volume', '거래량'],
  ['volumeRatio', '거래량 배율'],
  ['marketCap', '시가총액'],
  // 따로 보여줄 열이 없는 기준이면 RS를 보여준다
  ['name', 'RS'],
  ['closePrice', 'RS'],
])('휴대폰에서 %s로 정렬하면 관심, 종목, 현재가와 %s 열만 보인다', (key, label) => {
  const { container } = render(table({ sort: { key, dir: 'desc' } }))
  applyCss(true)
  const visible = (selector: string) =>
    [...container.querySelectorAll(selector)].flatMap((el, i) => (getComputedStyle(el).display === 'none' ? [] : [i]))
  const names = ['관심', ...COLUMNS.map(([name]) => name)]
  const expected = ['관심', '종목', '현재가', label].map((name) => names.indexOf(name))
  expect(visible('thead th')).toEqual(expected)
  expect(visible('tbody td')).toEqual(expected)
  // 등락률은 현재가 아래 보조 줄에 보인다
  expect(getComputedStyle(cell('현재가').querySelector('.sub')!).display).toBe('block')
})
