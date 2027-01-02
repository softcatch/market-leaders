import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { act, cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react'
import { createMemoryRouter } from 'react-router'
import { RouterProvider } from 'react-router/dom'
import { afterEach, beforeEach, expect, test, vi } from 'vitest'
import { mockResponse } from '../../shared/api/mock.ts'
import type { Leaders } from '../../shared/api/types.ts'
import { save } from '../../shared/storage.ts'
import { LeadersPage } from './LeadersPage.tsx'

const mock = async (url: URL) => {
  const { status, body } = mockResponse(url)
  return Response.json(body, { status })
}
let requests: Record<string, string>[] = []
let dateListRequests = 0
let respond = mock

beforeEach(() => {
  requests = []
  dateListRequests = 0
  respond = mock
  vi.stubGlobal('fetch', (input: unknown) => {
    const url = new URL(String(input), 'http://localhost')
    if (url.pathname === '/api/trading-dates') dateListRequests++
    if (url.pathname !== '/api/leaders') return mock(url)
    requests.push(Object.fromEntries(url.searchParams))
    return respond(url)
  })
})

afterEach(() => {
  cleanup()
  vi.unstubAllGlobals()
  save('ml.market', 'ALL')
  localStorage.clear()
})

// 앱의 Layout 대신 초점을 받을 main만 둔다
const Screen = () => (
  <main tabIndex={-1}>
    <LeadersPage />
  </main>
)

const renderPage = () =>
  render(
    <QueryClientProvider client={new QueryClient({ defaultOptions: { queries: { retry: false } } })}>
      <RouterProvider router={createMemoryRouter([{ path: '*', Component: Screen }], { initialEntries: ['/'] })} />
    </QueryClientProvider>,
  )

const openNear = async () => fireEvent.click(await screen.findByRole('tab', { name: /^근접/ }))
const slider = () => screen.getByRole<HTMLInputElement>('slider', { name: '신고가까지' })
const number = () => screen.getByRole<HTMLInputElement>('spinbutton', { name: '신고가까지 남은 거리' })
const change = (input: HTMLInputElement, value: string) => fireEvent.change(input, { target: { value } })
const lastRequest = (expected: Record<string, string>) =>
  waitFor(() => expect(requests.at(-1)).toMatchObject(expected))
const previousDay = async () => {
  const button = await screen.findByRole<HTMLButtonElement>('button', { name: '이전 거래일' })
  await waitFor(() => expect(button.disabled).toBe(false))
  fireEvent.click(button)
}

test('근접 기준은 0과 100도 그대로 요청하고, 범위를 벗어난 입력은 0이나 100이 된다', async () => {
  renderPage()
  await openNear()

  for (const [typed, used] of [['0', '0'], ['100', '100'], ['-3', '0'], ['150', '100']]) {
    change(number(), typed)
    await lastRequest({ tab: 'near', maxGap: used })
    expect([slider().value, number().value]).toEqual([used, used])
  }
})

test('근접 기준은 0이어도 다시 열면 유지되고, 저장값이 손상되면 5다', async () => {
  const { unmount } = renderPage()
  await openNear()
  change(number(), '0')
  await lastRequest({ maxGap: '0' })
  unmount()

  requests = []
  const reopened = renderPage()
  // 돌파 탭에서도 근접 탭의 종목 수를 세는 데 쓴다
  await lastRequest({ tab: 'breakout', maxGap: '0' })
  reopened.unmount()

  for (const broken of ['{깨진 값', '"많이"', '101', '-1']) {
    localStorage.setItem('ml.near', broken)
    requests = []
    const page = renderPage()
    await lastRequest({ maxGap: '5' })
    page.unmount()
  }
})

test('막대를 빠르게 움직이면 앞 값의 응답이 늦게 와도 마지막 값의 결과가 보인다', async () => {
  renderPage()
  await openNear()
  await screen.findByRole('link', { name: '서강디펜스' })
  const pending: { maxGap: string | null; answer: () => void }[] = []
  respond = (url) =>
    new Promise((resolve) => {
      pending.push({ maxGap: url.searchParams.get('maxGap'), answer: () => resolve(mock(url)) })
    })

  // 서강디펜스는 신고가까지 3.25%라 1이면 없고 4면 있다
  change(slider(), '1')
  change(slider(), '4')
  await lastRequest({ maxGap: '4' })
  const answer = (last: boolean) =>
    act(async () => {
      for (const request of pending) if ((request.maxGap === '4') === last) request.answer()
      await new Promise((resolve) => setTimeout(resolve, 20))
    })
  await answer(true)
  await screen.findByRole('link', { name: '서강디펜스' })
  await answer(false)
  expect(screen.getByRole('link', { name: '서강디펜스' })).toBeTruthy()
})

test('날짜를 바꿔도 탭과 근접 기준이 유지되고 링크에 날짜가 남으며, 상장폐지된 줄에는 링크와 별이 없다', async () => {
  renderPage()
  await openNear()
  change(number(), '10')
  await previousDay()
  await lastRequest({ tab: 'near', maxGap: '10', date: '2026-12-23' })

  const delisted = (await screen.findByText('옛샘정수')).closest('tr')!
  expect(within(delisted).getByText('상장폐지')).toBeTruthy()
  expect(within(delisted).getByText('82')).toBeTruthy()
  // 산업군 열과 휴대폰 보조 줄
  expect(within(delisted).getAllByText('수처리')).toHaveLength(2)
  expect(delisted.querySelectorAll('a, button, [tabindex]')).toHaveLength(0)

  const row = screen.getByRole('link', { name: '서강디펜스' }).closest('tr')!
  expect(within(row).getAllByRole('link').map((link) => link.getAttribute('href'))).toEqual([
    '/stocks/T00013?date=2026-12-23',
    '/sectors/2?date=2026-12-23',
  ])
  expect(within(row).getByRole('button', { name: '서강디펜스 관심 종목' })).toBeTruthy()
})

test('등락률이 없으면 "-", 산업군이 없으면 링크 없는 "미정"이 보이고 산업군으로 정렬하면 늘 맨 뒤다. 52주 최저가가 없으면 그 종목의 막대만 없다', async () => {
  respond = async (url) => {
    const body = mockResponse(url).body as { data: Leaders }
    const stocks = body.data.stocks.flatMap((s) => [
      s,
      { ...s, code: 'T00999', name: '멈춘상사', sector: null, highGapPct: 4.5, changeRate: null, low52w: null },
    ])
    return Response.json({ ...body, data: { ...body.data, stocks } })
  }
  renderPage()
  await openNear()

  const row = async (name: string) => (await screen.findByRole('link', { name })).closest('tr')!
  expect((await row('서강디펜스')).querySelector('.track i')).toBeTruthy()
  const stopped = await row('멈춘상사')
  // 등락률 열과 현재가 아래 보조 줄
  expect(within(stopped).getAllByText('-')).toHaveLength(2)
  expect(within(stopped).getByText('4.5%')).toBeTruthy()
  expect(stopped.querySelector('.track')).toBeNull()
  expect(within(stopped).getAllByText('미정')).toHaveLength(2)
  expect(within(stopped).getAllByRole('link')).toHaveLength(1)

  const header = screen.getByRole('columnheader', { name: '산업군' })
  for (const direction of ['ascending', 'descending']) {
    fireEvent.click(within(header).getByRole('button'))
    expect(header.getAttribute('aria-sort')).toBe(direction)
    expect(screen.getAllByRole('link', { name: /서강디펜스|멈춘상사/ }).map((a) => a.textContent)).toEqual([
      '서강디펜스', '멈춘상사',
    ])
  }
})

test('정렬 목록과 열 제목은 어느 쪽으로 바꿔도 같은 기준과 방향을 가리키고, 산업군은 그 기준일 때만 목록에 있다', async () => {
  renderPage()
  const menu = await screen.findByRole<HTMLSelectElement>('combobox', { name: '정렬' })
  const options = () => within(menu).getAllByRole('option').map((option) => option.textContent)
  const expectSort = (option: string, direction: string, header: string) => {
    expect(menu.selectedOptions[0].textContent).toBe(option)
    expect(screen.getByRole('button', { name: direction })).toBeTruthy()
    const sorted = screen.getAllByRole('columnheader').filter((th) => th.hasAttribute('aria-sort'))
    expect(sorted.map((th) => [th.textContent, th.getAttribute('aria-sort')])).toEqual([
      /낮은 순|가나다순/.test(direction) ? [`${header}▴`, 'ascending'] : [`${header}▾`, 'descending'],
    ])
  }
  const MENU = ['RS', '등락률', '신고가까지', '평균 대비 거래량', '현재가', '이름']
  expect(options()).toEqual(MENU)
  expectSort('RS', '높은 순', 'RS')

  const { value } = within(menu).getByRole<HTMLOptionElement>('option', { name: '신고가까지' })
  fireEvent.change(menu, { target: { value } })
  expectSort('신고가까지', '낮은 순', '신고가까지')
  fireEvent.click(screen.getByRole('button', { name: '낮은 순' }))
  expectSort('신고가까지', '높은 순', '신고가까지')

  fireEvent.click(screen.getByRole('button', { name: '종목' }))
  expectSort('이름', '가나다순', '종목')
  fireEvent.click(screen.getByRole('button', { name: '산업군' }))
  expectSort('산업군', '가나다순', '산업군')
  expect(options()).toEqual([...MENU, '산업군'])
})

test('공개된 날짜가 없어 거래일 목록과 주도주가 모두 DATE-002로 실패하면 "다시 시도"가 보인다', async () => {
  vi.stubGlobal('fetch', async () =>
    Response.json({ success: false, error: { code: 'DATE-002', message: '지어낸 오류' } }, { status: 400 }),
  )
  renderPage()
  expect((await screen.findByRole('alert')).textContent).toContain('데이터를 불러오지 못했습니다.')
  expect(screen.getByRole('button', { name: '다시 시도' })).toBeTruthy()
})

// 세 화면의 공통 규칙이라 이 화면에서만 확인한다
test('날짜나 시장을 바꾼 뒤 실패하면 이전 결과가 사라지고, "다시 시도"를 눌러도 초점을 잃지 않는다', async () => {
  renderPage()
  const changes = [previousDay, async () => fireEvent.click(screen.getByRole('button', { name: '코스피' }))]
  for (const changeCondition of changes) {
    await screen.findByRole('link', { name: '달빛중공업' })
    respond = () => Promise.reject(new TypeError('연결 실패'))
    await changeCondition()

    expect((await screen.findByRole('alert')).textContent).toContain('데이터를 불러오지 못했습니다.')
    expect(screen.queryByText('달빛중공업')).toBeNull()

    respond = mock
    const retry = screen.getByRole('button', { name: '다시 시도' })
    act(() => retry.focus())
    fireEvent.click(retry)
    await screen.findByRole('link', { name: '달빛중공업' })
    expect(document.activeElement).toBe(screen.getByRole('main'))
  }
  // 이미 받은 거래일 목록은 다시 받지 않는다
  expect(dateListRequests).toBe(1)
})

// 세 화면이 같은 LoadError를 쓰므로 이 화면에서만 확인한다
test('거래일 목록과 주도주가 모두 실패한 뒤 복구되고 "다시 시도"를 누르면 표와 날짜 칸이 살아나 다른 날짜를 고를 수 있다', async () => {
  const recovered = fetch
  vi.stubGlobal('fetch', () => Promise.reject(new TypeError('연결 실패')))
  renderPage()
  await screen.findByRole('alert')

  vi.stubGlobal('fetch', recovered)
  fireEvent.click(screen.getByRole('button', { name: '다시 시도' }))
  await screen.findByRole('link', { name: '달빛중공업' })
  const dateInput = screen.getByRole<HTMLInputElement>('textbox', { name: /^기준 날짜/ })
  await waitFor(() => expect([dateInput.disabled, dateInput.value]).toEqual([false, '2026.12.24']))

  await previousDay()
  await lastRequest({ date: '2026-12-23' })
  await screen.findByRole('link', { name: '달빛중공업' })
  expect(dateInput.value).toBe('2026.12.23')
})
