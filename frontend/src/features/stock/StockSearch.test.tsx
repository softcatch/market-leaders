import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { act, cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react'
import { createMemoryRouter } from 'react-router'
import { RouterProvider } from 'react-router/dom'
import { afterEach, beforeEach, describe, expect, test, vi } from 'vitest'
import type { StockListItem } from '../../shared/api/types.ts'
import { StockSearch } from './StockSearch.tsx'

const stock = (code: string, name: string): StockListItem => ({
  code, name, market: 'KOSDAQ', sector: { id: 1, name: '조선' },
  closePrice: 1000, changeRate: 1, rs: 50, isDelisted: false, volumeRatio: 1,
  volume: 1, tradingValue: 1000, marketCap: 1000, isNewHigh: false,
})

const THREE = [stock('T1', '달빛하나'), stock('T2', '달빛둘'), stock('T3', '달빛셋')]

// 취소를 무시하고 answer나 fail을 부를 때만 응답하는 서버. 응답 순서를 테스트가 정한다
let requests: {
  params: Record<string, string>
  answer: (stocks: StockListItem[]) => void
  fail: () => void
}[] = []

beforeEach(() => {
  requests = []
  vi.stubGlobal('fetch', (input: unknown) => {
    const { searchParams } = new URL(String(input), 'http://localhost')
    return new Promise<Response>((resolve, reject) => {
      requests.push({
        params: Object.fromEntries(searchParams),
        answer: (stocks) =>
          resolve(
            Response.json({
              success: true,
              asOf: '2026-12-24',
              data: { totalCount: stocks.length, totalPages: Math.min(stocks.length, 1), stocks },
            }),
          ),
        fail: () => reject(new TypeError('연결 실패')),
      })
    })
  })
})

afterEach(() => {
  cleanup()
  vi.restoreAllMocks()
  vi.unstubAllGlobals()
  localStorage.clear()
})

let client: QueryClient
let router: ReturnType<typeof createMemoryRouter>

const renderSearch = (path = '/', reactStrictMode = false) => {
  client = new QueryClient({ defaultOptions: { queries: { retry: false } } })
  router = createMemoryRouter([{ path: '*', Component: StockSearch }], {
    initialEntries: [path],
  })
  render(
    <QueryClientProvider client={client}>
      <RouterProvider router={router} />
    </QueryClientProvider>,
    { reactStrictMode },
  )
  return () => router.state.location.pathname
}

const input = () => screen.getByRole('combobox', { name: '종목 검색' })
const type = (value: string) => fireEvent.change(input(), { target: { value } })
const press = (key: string, init = {}) => fireEvent.keyDown(input(), { key, ...init })
const wait = (ms = 20) => act(() => new Promise<void>((resolve) => setTimeout(resolve, ms)))

const requested = (query: string) =>
  waitFor(() => {
    const request = requests.find(({ params }) => params.query === query)
    if (!request) throw new Error(`"${query}" 요청이 없다`)
    return request
  })

const search = async (query: string, stocks: StockListItem[]) => {
  type(query)
  const request = await requested(query)
  request.answer(stocks)
  return stocks.length > 0 ? screen.findAllByRole('option') : []
}

const names = () => screen.queryAllByRole('option').map((option) => option.textContent)

const expectClosed = () => {
  expect(input().getAttribute('aria-expanded')).toBe('false')
  expect(screen.queryByRole('listbox')).toBeNull()
}

test('검색 결과를 8개까지 시장, 코드와 함께 보여준다', async () => {
  renderSearch()
  expectClosed()

  const options = await search('달빛', Array.from({ length: 10 }, (_, i) => stock(`T${i}`, `달빛${i}호`)))

  expect(options).toHaveLength(8)
  for (const text of ['달빛0호', 'T0', '코스닥']) expect(options[0].textContent).toContain(text)
  expect(input().getAttribute('aria-expanded')).toBe('true')
  expect(input().getAttribute('aria-controls')).toBe(screen.getByRole('listbox').id)
})

test('주소의 date와 고른 시장은 검색 요청에 넣지 않는다', async () => {
  localStorage.setItem('ml.market', '"KOSPI"')
  renderSearch('/stocks?date=2025-03-14')
  await search('달빛', THREE)

  expect(requests.map(({ params }) => params)).toEqual([{ query: '달빛' }])
})

test('화살표로 고르고 Enter로 이동하면 목록이 닫힌다', async () => {
  const path = renderSearch()
  // 키보드만으로 들어올 수 있다
  expect(input().tabIndex).toBe(0)
  await search('달빛', THREE)
  expect(input().hasAttribute('aria-activedescendant')).toBe(false)

  // 끝에서 누르면 반대쪽 끝으로 간다
  for (const [key, index] of [
    ['ArrowDown', 0],
    ['ArrowUp', 2],
    ['ArrowDown', 0],
    ['ArrowDown', 1],
  ] as const) {
    press(key)
    const options = screen.getAllByRole('option')
    expect(options.map((option) => option.getAttribute('aria-selected'))).toEqual(
      options.map((_, i) => String(i === index)),
    )
    expect(input().getAttribute('aria-activedescendant')).toBe(options[index].id)
  }

  press('Enter')
  await waitFor(() => expect(path()).toBe('/stocks/T2'))
  expectClosed()
})

test('고른 것이 없을 때 Enter는 첫 결과로 이동한다', async () => {
  const path = renderSearch()
  await search('달빛', THREE)

  press('Enter')
  await waitFor(() => expect(path()).toBe('/stocks/T1'))
  expectClosed()
})

test('결과를 누르면 그 종목으로 이동하고 목록이 닫힌다', async () => {
  const path = renderSearch()
  const options = await search('달빛', THREE)

  fireEvent.click(options[2])
  await waitFor(() => expect(path()).toBe('/stocks/T3'))
  expectClosed()
})

test.each(['클릭으로', 'Enter로'])('%s 종목 상세에 가도 주소의 date만 이어진다', async (how) => {
  const path = renderSearch('/stocks?date=2025-03-14&sort=rs')
  const [option] = await search('달빛', THREE)

  if (how === '클릭으로') fireEvent.click(option)
  else press('Enter')

  await waitFor(() => expect(path()).toBe('/stocks/T1'))
  expect(router.state.location.search).toBe('?date=2025-03-14')
})

test.each([
  ['클릭으로', 'abc'],
  ['Enter로', 'abc'],
  ['클릭으로', '2025-02-30'],
  ['Enter로', '2025-02-30'],
])('%s 종목 상세에 갈 때 형식이 틀린 date(%s)는 잇지 않는다', async (how, date) => {
  const path = renderSearch(`/stocks?date=${date}`)
  const [option] = await search('달빛', THREE)

  if (how === '클릭으로') fireEvent.click(option)
  else press('Enter')

  await waitFor(() => expect(path()).toBe('/stocks/T1'))
  expect(router.state.location.search).toBe('')
})

test('고른 뒤 같은 검색어의 결과가 줄어들면 Enter는 첫 결과로 이동한다', async () => {
  const path = renderSearch()
  await search('달빛', THREE)
  press('ArrowDown')
  press('ArrowDown')

  // 창에 다시 돌아왔을 때처럼 같은 검색어를 다시 요청한다
  act(() => void client.invalidateQueries())
  await waitFor(() => expect(requests).toHaveLength(2))
  requests[1].answer([stock('T9', '달빛아홉')])
  await waitFor(() => expect(names()).toEqual([expect.stringContaining('달빛아홉')]))

  press('Enter')
  await waitFor(() => expect(path()).toBe('/stocks/T9'))
  expectClosed()
})

test.each(['클릭으로', 'Enter로'])('종목코드에 주소의 특수 글자가 있어도 %s 그 종목에 이동한다', async (how) => {
  const path = renderSearch()
  const code = 'a/b?x=1#y'
  const [option] = await search('달빛', [stock(code, '달빛특수')])

  if (how === '클릭으로') fireEvent.click(option)
  else press('Enter')

  await waitFor(() => expect(path()).not.toBe('/'))
  const segments = path().split('/')
  expect(segments).toHaveLength(3)
  expect(segments.map(decodeURIComponent)).toEqual(['', 'stocks', code])
})

test('Esc는 목록을 닫고, 닫힌 뒤의 Enter는 이동하지 않는다', async () => {
  const path = renderSearch()
  await search('달빛', THREE)

  press('Escape')
  expectClosed()
  press('Enter')
  await wait()
  expect(path()).toBe('/')
})

test('한글 조합 중의 키는 무시한다', async () => {
  const path = renderSearch()
  await search('달빛', THREE)

  // Safari는 조합을 끝내는 키를 isComposing 없이 keyCode 229로 보낸다
  for (const key of ['ArrowDown', 'Escape', 'Enter']) {
    press(key, { isComposing: true })
    press(key, { keyCode: 229 })
  }
  await wait()

  expect(path()).toBe('/')
  expect(names()).toHaveLength(3)
  expect(input().hasAttribute('aria-activedescendant')).toBe(false)
})

test('0건이면 안내 문구를 보여준다', async () => {
  renderSearch()
  await search('없는종목', [])

  expect(
    await screen.findByText('찾는 종목이 없습니다. 종목명이나 종목코드를 확인해 주세요.'),
  ).toBeTruthy()
  expect(names()).toEqual([])
})

test('"가" 응답이 "가나" 응답보다 늦게 와도 "가나" 결과가 보인다', async () => {
  renderSearch()
  type('가')
  const late = await requested('가')
  await search('가나', [stock('T2', '가나상사')])

  late.answer([stock('T1', '가람전자')])
  await wait()

  expect(names()).toEqual([expect.stringContaining('가나상사')])
})

test('새 결과를 기다리는 동안 Enter는 이전 검색어의 종목으로 이동하지 않는다', async () => {
  const path = renderSearch()
  await search('달빛', THREE)

  // 요청을 보내기 전과 보낸 뒤를 모두 본다
  type('은하')
  press('Enter')
  const request = await requested('은하')
  press('Enter')
  await wait()
  expect(path()).toBe('/')
  // 아직 모르는 결과를 0건이라고 알리지 않는다
  expect(screen.queryByText(/찾는 종목이 없습니다/)).toBeNull()

  request.answer([stock('T9', '은하수반도체')])
  await waitFor(() => expect(['/', '/stocks/T9']).toContain(path()))
  await wait()
  expect(path()).not.toBe('/stocks/T1')
})

test.each([
  ['지우면', ''],
  ['공백만 남기면', '  '],
])('검색어를 %s 요청하지 않고 목록이 닫힌다', async (_, empty) => {
  renderSearch()
  await search('달빛', THREE)

  type(empty)
  expectClosed()
  // 입력을 잠시 모았다가 요청하는 구현도 잡을 만큼 기다린다
  await wait(500)
  expectClosed()
  expect(requests).toHaveLength(1)
})

const failure = () => screen.queryByRole('alert')
const retryButton = () => screen.getByRole<HTMLButtonElement>('button', { name: '다시 시도' })

const searchAndFail = async (query: string) => {
  act(() => input().focus())
  type(query)
  const request = await requested(query)
  request.fail()
  await screen.findByRole('alert')
}

// 버튼에 초점을 두고 누른 뒤, 다시 보낸 요청을 돌려준다
const retry = async () => {
  const count = requests.length
  act(() => retryButton().focus())
  fireEvent.click(retryButton())
  await waitFor(() => expect(requests).toHaveLength(count + 1))
  return requests[count]
}

test('기다리는 중에는 열리지 않고, 실패하면 결과 목록 자리에 문구와 "다시 시도"를 보여준다', async () => {
  const path = renderSearch()
  type('달빛')
  const request = await requested('달빛')
  await wait()
  expectClosed()
  expect(failure()).toBeNull()

  request.fail()
  const alert = await screen.findByRole('alert')
  expect(alert.textContent).toContain('검색하지 못했습니다.')
  expect(alert.closest('.hits')).not.toBeNull()
  expect(alert.closest('.hits')?.contains(retryButton())).toBe(true)
  expect(retryButton().tabIndex).toBe(0)
  expect(screen.queryByText(/찾는 종목이 없습니다/)).toBeNull()

  // 실패 문구는 고를 수 있는 항목이 아니다
  expect(names()).toEqual([])
  for (const key of ['ArrowDown', 'ArrowUp', 'Enter']) press(key)
  await wait()
  expect(input().hasAttribute('aria-activedescendant')).toBe(false)
  expect(path()).toBe('/')
  expect(failure()).not.toBeNull()

  press('Escape')
  expectClosed()
  expect(failure()).toBeNull()
})

test.each<[string, StockListItem[]]>([
  ['결과가 있으면', THREE],
  ['0건이면', []],
])('"다시 시도"가 성공해 %s 실패 문구가 결과로 바뀌고, 그동안 목록과 초점을 잃지 않는다', async (_, stocks) => {
  renderSearch()
  await searchAndFail('달빛')
  const expectFocusKept = () =>
    expect(document.querySelector('.find')?.contains(document.activeElement)).toBe(true)

  const again = await retry()
  expect(again.params).toEqual({ query: '달빛' })
  await wait()
  expect(failure()?.textContent).toContain('검색하지 못했습니다.')
  expectFocusKept()

  again.answer(stocks)
  await waitFor(() => expect(failure()).toBeNull())
  expect(names()).toHaveLength(stocks.length)
  expect(screen.queryAllByText(/찾는 종목이 없습니다/)).toHaveLength(stocks.length === 0 ? 1 : 0)
  expect(input().getAttribute('aria-expanded')).toBe('true')
  expectFocusKept()
})

test('"다시 시도"가 또 실패해도 문구가 남고 다시 누를 수 있다', async () => {
  renderSearch()
  await searchAndFail('달빛')

  const second = await retry()
  second.fail()
  await wait()
  expect(failure()).not.toBeNull()

  const third = await retry()
  third.answer(THREE)
  expect(await screen.findAllByRole('option')).toHaveLength(3)
  expect(failure()).toBeNull()
})

// 알림이 같은 요소로 남으면 화면 낭독기가 두 번째 실패를 읽지 않고, 버튼이 새로 생기면 초점을 잃는다
test('다시 시도하는 동안 버튼으로 옮긴 초점은 또 실패해도 남고, 알림만 새로 생긴다', async () => {
  renderSearch()
  await searchAndFail('달빛')
  const alert = failure()
  const button = retryButton()

  const again = await retry()
  act(() => button.focus())
  const focus = vi.spyOn(HTMLElement.prototype, 'focus')
  again.fail()

  await waitFor(() => expect(failure()).not.toBe(alert))
  expect(failure()?.textContent).toContain('검색하지 못했습니다.')
  expect(retryButton()).toBe(button)
  expect(document.activeElement).toBe(button)
  // 옮겼다가 돌아와도 화면 낭독기가 다시 읽을 수 있으므로 한 번도 옮기지 않아야 한다
  expect(focus).not.toHaveBeenCalled()
})

test('이전 검색어의 실패가 늦게 와도 새 검색어의 결과를 덮지 않는다', async () => {
  renderSearch()
  type('가')
  const late = await requested('가')
  await search('가나', [stock('T2', '가나상사')])

  late.fail()
  await wait()
  expect(names()).toEqual([expect.stringContaining('가나상사')])
  expect(failure()).toBeNull()
})

test('이전 검색어의 결과가 늦게 와도 새 검색어의 실패를 덮지 않는다', async () => {
  renderSearch()
  type('가')
  const late = await requested('가')
  await searchAndFail('가나')

  late.answer([stock('T1', '가람전자')])
  await wait()
  expect(names()).toEqual([])
  expect(failure()).not.toBeNull()
})

test.each(['실패', '결과'])('다시 시도하는 중에 검색어를 바꾸면 늦게 온 이전 %s가 새 검색어를 덮지 않는다', async (kind) => {
  renderSearch()
  await searchAndFail('가')
  const late = await retry()

  type('가나')
  const next = await requested('가나')
  // 새 검색어를 기다리는 동안 이전 실패를 새 검색어의 실패처럼 보여주지 않는다
  expect(failure()).toBeNull()
  expectClosed()

  if (kind === '실패') late.fail()
  else late.answer([stock('T1', '가람전자')])
  await wait()
  expect(failure()).toBeNull()
  expectClosed()

  next.answer([stock('T2', '가나상사')])
  await screen.findByRole('option')
  expect(names()).toEqual([expect.stringContaining('가나상사')])
  expect(failure()).toBeNull()
})

test('결과가 있던 검색어를 다시 받다가 실패하면 이전 결과를 남기지 않고 Enter로 이동하지 않는다', async () => {
  const path = renderSearch()
  await search('달빛', THREE)

  act(() => void client.invalidateQueries())
  await waitFor(() => expect(requests).toHaveLength(2))
  requests[1].fail()

  await screen.findByRole('alert')
  expect(names()).toEqual([])
  press('Enter')
  await wait()
  expect(path()).toBe('/')
})

test('전에 실패한 검색어를 다시 입력하면 기다리는 중에는 실패 문구를 보여주지 않는다', async () => {
  renderSearch()
  await searchAndFail('가')
  await search('가나', THREE)

  type('가')
  await waitFor(() => expect(requests).toHaveLength(3))
  await wait()
  expect(failure()).toBeNull()
  expectClosed()

  requests[2].fail()
  expect(await screen.findByRole('alert')).toBeTruthy()
})

// 입력 칸에서 누르는 Esc는 위의 '기다리는 중에는 열리지 않고' 테스트가 확인한다
test('"다시 시도"에서 Esc를 누르면 실패 문구가 닫히고 초점이 입력 칸으로 간다', async () => {
  renderSearch()
  await searchAndFail('달빛')
  act(() => retryButton().focus())

  fireEvent.keyDown(retryButton(), { key: 'Escape' })
  expect(failure()).toBeNull()
  expectClosed()
  expect(document.activeElement).toBe(input())
  expect(requests).toHaveLength(1)
})

// 다시 연결됐을 때처럼 누르지 않아도 다시 받는다
const refetchAndAnswer = async (stocks: StockListItem[]) => {
  const count = requests.length
  act(() => void client.invalidateQueries())
  await waitFor(() => expect(requests).toHaveLength(count + 1))
  requests[count].answer(stocks)
  await waitFor(() => expect(failure()).toBeNull())
}

describe.each([false, true])('자동으로 다시 받아 성공할 때의 초점(StrictMode %s)', (strict) => {
  test.each<[string, StockListItem[]]>([
    ['결과가 있으면', THREE],
    ['0건이면', []],
  ])('실패 상자 안에 있었고 %s 입력 칸으로 가고 목록이 열려 있다', async (_, stocks) => {
    renderSearch('/', strict)
    await searchAndFail('달빛')
    act(() => retryButton().focus())

    await refetchAndAnswer(stocks)
    expect(document.activeElement).toBe(input())
    expect(input().getAttribute('aria-expanded')).toBe('true')
  })

  test('실패 상자 밖에 있으면 실패가 나타나고 사라져도 그대로다', async () => {
    const outside = document.body.appendChild(document.createElement('button'))
    try {
      renderSearch('/', strict)
      type('달빛')
      const request = await requested('달빛')
      act(() => outside.focus())
      request.fail()
      await screen.findByRole('alert')
      expect(document.activeElement).toBe(outside)

      await refetchAndAnswer(THREE)
      expect(document.activeElement).toBe(outside)
    } finally {
      outside.remove()
    }
  })
})

// 입력 칸은 초점을 받으면 열리므로, 상자가 사라질 때 초점을 옮기면 닫은 상자가 다시 열릴 수 있다
test('"다시 시도"에 초점이 있을 때 바깥을 누르면 실패 상자가 닫힌 채로 있다', async () => {
  renderSearch()
  await searchAndFail('달빛')
  act(() => retryButton().focus())

  fireEvent.pointerDown(document.body)
  await wait()
  expect(failure()).toBeNull()
  expectClosed()
})
