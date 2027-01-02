import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react'
import { createBrowserRouter } from 'react-router'
import { RouterProvider } from 'react-router/dom'
import { afterEach, beforeEach, expect, test, vi } from 'vitest'
import { shouldRetry } from '../shared/api/client.ts'
import { mockResponse } from '../shared/api/mock.ts'
import type { StockList } from '../shared/api/types.ts'
import { save } from '../shared/storage.ts'
import { hideToast } from '../shared/toast.ts'
import { routes } from './routes.ts'

// jsdom은 차트를 그리지 못한다
vi.mock('../shared/chart/StockChart.tsx', () => ({ StockChart: () => null }))

type Body = Record<string, unknown>

let router: ReturnType<typeof createBrowserRouter>
let searches: Body[]
// 테스트가 검색의 답을 바꿀 때만 넣는다
let answer: ((body: Body) => Response | Promise<Response>) | undefined
let sectorsFail: boolean
const scrollTo = vi.fn()
const SCREENS = 'ml.screens'

// 3쪽까지 있고 어느 쪽이든 같은 종목이다. 마지막 쪽을 넘으면 docs/04처럼 종목만 비어 있다
const found = ({ date, page = 1 }: Body, totalCount = 120) => {
  const url = new URL('/api/stocks', 'http://localhost')
  if (date) url.searchParams.set('date', String(date))
  const body = mockResponse(url).body as { data: StockList }
  const stocks = Number(page) <= 3 ? body.data.stocks : []
  return Response.json({ ...body, data: { totalCount, totalPages: 3, stocks } })
}

beforeEach(() => {
  searches = []
  answer = undefined
  sectorsFail = false
  scrollTo.mockReset()
  vi.stubGlobal('scrollTo', scrollTo)
  vi.stubGlobal('fetch', async (input: unknown, init?: RequestInit) => {
    const url = new URL(String(input), 'http://localhost')
    if (url.pathname === '/api/screener') {
      expect(init?.method).toBe('POST')
      expect(new Headers(init?.headers).get('Content-Type')).toMatch('application/json')
      const body = JSON.parse(String(init?.body)) as Body
      searches.push(body)
      return answer ? answer(body) : found(body)
    }
    if (sectorsFail && url.pathname === '/api/sectors') {
      return Response.json({ success: false, error: { code: 'TEST-500', message: '지어낸 오류' } }, { status: 500 })
    }
    const { status, body } = mockResponse(url)
    return Response.json(body, { status })
  })
})

const close = () => {
  cleanup()
  router.dispose()
}

afterEach(() => {
  close()
  window.history.replaceState(null, '', '/')
  vi.unstubAllGlobals()
  vi.restoreAllMocks()
  save('ml.market', 'ALL')
  save(SCREENS, [])
  localStorage.clear()
  sessionStorage.clear()
})

// 방문 기록과 재시도까지 보므로 앱과 같은 라우터와 재시도 규칙을 쓴다
const open = async (path = '/screener') => {
  window.history.pushState(null, '', path)
  router = createBrowserRouter(routes)
  render(
    <QueryClientProvider client={new QueryClient({ defaultOptions: { queries: { retry: shouldRetry, retryDelay: 0 } } })}>
      <RouterProvider router={router} />
    </QueryClientProvider>,
  )
  await screen.findByRole('heading', { level: 1, name: '조건 검색' })
}

const click = (name: string | RegExp) => fireEvent.click(screen.getByRole('button', { name }))
// 표의 열 제목과 쪽 버튼은 결과가 온 뒤에 있다
const sortBy = async (name: string) =>
  fireEvent.click(within(await screen.findByRole('table')).getByRole('button', { name }))
const goToPage = async (name: string) => fireEvent.click(await screen.findByRole('button', { name }))
const chips = () => within(screen.getByRole('group', { name: '조건' }))
const add = (name: string) => fireEvent.click(chips().getByRole('button', { name }))
const picked = () => chips().queryAllByRole('button', { pressed: true }).map((chip) => chip.textContent)
const search = () => click(/^(조건 \d+개로 )?검색$/)

const field = (condition: string, label: string) => {
  const row = screen.getAllByRole('listitem').find((li) => new RegExp(`^\\d+\\. ${condition}`).test(li.textContent!))!
  return within(row).getByLabelText<HTMLInputElement | HTMLSelectElement>(label)
}
// 목록은 보이는 글자로 고른다
const fill = async (condition: string, label: string, value: string) => {
  const target = field(condition, label)
  if (target instanceof HTMLInputElement) return fireEvent.change(target, { target: { value } })
  const option = await within(target).findByRole<HTMLOptionElement>('option', { name: value })
  fireEvent.change(target, { target: { value: option.value } })
}
const unit = (condition: string, value: string) => fill(condition, `${condition} 봉 단위`, value)
const addRs = async (value = '87') => {
  add('RS')
  await fill('RS', 'RS', value)
}
const COUNT = '횟수, 비우면 1번'
const SINCE = '넘은 지, 비우면 1'

// 생략한 것과 같은 값(null, 일봉, 1번, 넘은 지 1 이상, #197에서 더한 기간 1)은 보내든 빼든 같게 본다
const conditionsOf = (body: Body) => {
  const { date: _date, market: _market, sort: _sort, dir: _dir, page: _page, ...conditions } = body
  const cleaned = JSON.parse(
    JSON.stringify(conditions, (key, value) =>
      value === null || (key === 'interval' && value === 'day') || (key === 'minCount' && value === 1) ? undefined : value,
    ),
  )
  for (const key of ['bullishStreak', 'risingStreak', 'psychology', 'aboveMa50']) {
    if (cleaned[key]) cleaned[key] = { within: 1, ...cleaned[key] }
  }
  if (cleaned.goldenCross?.min === 1) delete cleaned.goldenCross.min
  return {
    ...('minRs' in cleaned && { minRsWithin: 1 }),
    ...('maxGap' in cleaned && { maxGapWithin: 1 }),
    ...cleaned,
  }
}

// 표의 정렬(▴ 오름차순, ▾ 내림차순)과 지금 쪽
const view = () => [...document.querySelectorAll('main :is(th[aria-sort], .pages [aria-current])')].map((e) => e.textContent)
const expectView = (expected: string[]) => waitFor(() => expect(view()).toEqual(expected))
// 보내면 안 되는 요청이 뒤늦게 나가는지 볼 만큼 기다린다
const settle = () => new Promise((resolve) => setTimeout(resolve, 50))

test('검색을 눌러야 찾고, 고른 조건의 개수와 구분이 보이며, 한 번에 풀 수 있다', async () => {
  await open()
  screen.getByText(/조건을 고르고 검색을 눌러 주세요/)
  screen.getByRole('heading', { name: '고른 조건 없음' })

  add('이동평균선 위')
  await addRs()
  screen.getByRole('heading', { name: '고른 조건 2개' })
  expect(picked()).toEqual(['RS', '이동평균선 위'])
  await settle()
  expect(searches).toEqual([])

  click('조건 2개로 검색')
  await screen.findByRole('link', { name: '달빛중공업' })
  await waitFor(() => expect(document.querySelector('main')!.textContent).toContain('조건 2개를 모두 만족하는 종목 120종목'))

  click('조건 모두 풀기')
  screen.getByRole('heading', { name: '고른 조건 없음' })
  expect(picked()).toEqual([])
  screen.getByText(/조건이 바뀌었습니다. 검색을 눌러 주세요/)
  await settle()
  expect(searches).toHaveLength(1)
})

// 11가지 조건을 모두 한 번 이상 쓰고, 0이나 반대 방향처럼 빠뜨리기 쉬운 값을 넣는다
test.each<[string, () => Promise<unknown>, Body]>([
  ['조건 없음', async () => {}, {}],
  [
    '11가지 조건',
    async () => {
      add('양봉, 음봉')
      await unit('양봉, 음봉', '주봉')
      await fill('양봉, 음봉', '기간', '52')
      await fill('양봉, 음봉', '캔들', '음봉')
      await fill('양봉, 음봉', COUNT, '3')
      add('거래량 급증')
      // 월봉에는 120이 없어 60으로 바뀐다
      await fill('거래량 급증', '평균 기간', '120일')
      await unit('거래량 급증', '월봉')
      await fill('거래량 급증', '기간', '12')
      await fill('거래량 급증', '평균 대비 거래량', '2.5')
      await fill('거래량 급증', '캔들', '아무 봉')
      add('등락률')
      await fill('등락률', '기간', '250')
      await fill('등락률', '등락률', '-1.5')
      add('연속 양봉')
      await unit('연속 양봉', '주봉')
      await fill('연속 양봉', '기간', '52')
      await fill('연속 양봉', '연속 기간', '3')
      add('연속 상승')
      await unit('연속 상승', '월봉')
      await fill('연속 상승', '기간', '12')
      await fill('연속 상승', '연속 기간', '2')
      add('투자심리도')
      await unit('투자심리도', '주봉')
      await fill('투자심리도', '기간', '10')
      await addRs()
      await fill('RS', '기간', '250')
      add('신고가까지 남은 거리')
      await fill('신고가까지 남은 거리', '기간', '20')
      await fill('신고가까지 남은 거리', '신고가까지 남은 거리', '0')
      add('이동평균선 위')
      await unit('이동평균선 위', '월봉')
      await fill('이동평균선 위', '기간', '6')
      await fill('이동평균선 위', '이동평균선', '20개월선')
      add('골든크로스')
      await unit('골든크로스', '주봉')
      await fill('골든크로스', '긴 이동평균선', '120주선')
      await fill('골든크로스', '짧은 이동평균선', '5주선')
      await fill('골든크로스', '기간', '51')
      add('산업군')
      await fill('산업군', '산업군', '방산')
    },
    {
      candle: { interval: 'week', within: 52, type: 'bearish', minCount: 3 },
      volume: { interval: 'month', within: 12, average: 60, minRatio: 2.5 },
      change: { within: 250, minRate: -1.5 },
      bullishStreak: { interval: 'week', within: 52, min: 3 },
      risingStreak: { interval: 'month', within: 12, min: 2 },
      psychology: { interval: 'week', within: 10, min: 75 },
      minRs: 87,
      minRsWithin: 250,
      maxGap: 0,
      maxGapWithin: 20,
      aboveMa50: { interval: 'month', within: 6, average: 20 },
      goldenCross: { interval: 'week', short: 5, long: 120, max: 51 },
      sectorId: 2,
    },
  ],
  [
    '미리 만든 조건과 반대 방향',
    async () => {
      click('거래량이 터진 양봉')
      add('투자심리도')
      await fill('투자심리도', '투자심리도', '0')
      await fill('투자심리도', '이상 또는 이하', '이하')
      add('골든크로스')
      await fill('골든크로스', '긴 이동평균선', '120일선')
      await fill('골든크로스', '짧은 이동평균선', '60일선')
      await unit('골든크로스', '월봉')
      await fill('골든크로스', '기간', '11')
      await fill('골든크로스', SINCE, '4')
    },
    {
      volume: { within: 5, average: 20, minRatio: 2, candle: 'bullish' },
      psychology: { within: 1, max: 0 },
      goldenCross: { interval: 'month', short: 20, long: 60, min: 4, max: 11 },
    },
  ],
])('%s(으)로 검색하면 API 형식대로 보낸다', async (_, choose, expected) => {
  await open()
  await choose()
  search()

  await waitFor(() => expect(searches).toHaveLength(1))
  expect(conditionsOf(searches[0])).toEqual(expected)
})

test.each<[string, string, string, string, string?]>([
  ['RS', 'RS', '100', '99'],
  ['RS', '기간', '251', '250'],
  ['골든크로스', SINCE, '31', '30'],
  ['양봉, 음봉', '기간', '13', '12', '월봉'],
  ['양봉, 음봉', COUNT, '2', '1'],
  ['거래량 급증', '평균 대비 거래량', '0', '0.5'],
  // API는 소수 4자리까지만 받는다
  ['등락률', '등락률', '1.23456', '1.2345'],
])('%s의 %s에 %s을 넣으면 검색하지 않고 틀린 칸을 알리며, %s로 고치면 검색한다', async (condition, label, bad, good, bars) => {
  await open()
  add(condition)
  if (bars) await unit(condition, bars)
  await fill(condition, label, bad)
  search()
  await waitFor(() => expect(field(condition, label).getAttribute('aria-invalid')).toBe('true'))
  await settle()
  expect(searches).toEqual([])

  await fill(condition, label, good)
  search()
  await waitFor(() => expect(searches).toHaveLength(1))
})

test('기간의 처음 값은 조건과 봉 단위마다 정해져 있고, 고치지 않았으면 봉 단위를 바꿀 때 새 처음 값이 된다', async () => {
  // 일봉, 주봉, 월봉 순서
  const initial: Record<string, string[]> = {
    '양봉, 음봉': ['1', '1', '1'],
    '거래량 급증': ['5', '5', '5'],
    등락률: ['1', '1', '1'],
    '연속 양봉': ['30', '20', '5'],
    '연속 상승': ['30', '20', '5'],
    투자심리도: ['1', '1', '1'],
    '이동평균선 위': ['1', '1', '1'],
    골든크로스: ['30', '20', '5'],
  }
  await open()
  add('RS')
  add('신고가까지 남은 거리')
  expect([field('RS', '기간').value, field('신고가까지 남은 거리', '기간').value]).toEqual(['1', '1'])

  const shown: Record<string, string[]> = {}
  for (const name of Object.keys(initial)) {
    add(name)
    shown[name] = [field(name, '기간').value]
    for (const bars of ['주봉', '월봉']) {
      await unit(name, bars)
      shown[name].push(field(name, '기간').value)
    }
  }
  expect(shown).toEqual(initial)
})

test('이동평균선은 5, 20, 60, 120 중에서 고르고 월봉에는 120이 없으며, 처음 값은 60이다', async () => {
  await open()
  add('이동평균선 위')
  const line = () => field('이동평균선 위', '이동평균선') as HTMLSelectElement
  const values = () => [...line().options].map(({ value }) => value)
  expect(values()).toEqual(['5', '20', '60', '120'])
  expect(line().value).toBe('60')
  await unit('이동평균선 위', '월봉')
  expect(values()).toEqual(['5', '20', '60'])
})

// 값은 [기간, 함께 줄어드는 칸] 순서
test.each<[string, string, string, string[], string[]]>([
  ['양봉, 음봉', COUNT, '주봉', ['100', '80'], ['52', '52']],
  // 처음 값 그대로 둔 기간이 30에서 20으로 줄어 "넘은 지"가 더 커진다
  ['골든크로스', SINCE, '주봉', ['30', '25'], ['20', '20']],
  // 고친 기간은 한도 안이면 그대로다
  ['이동평균선 위', '이동평균선', '월봉', ['8', '120'], ['8', '60']],
])('%s의 기간과 %s을(를) %s에 맞지 않는 값으로 두고 바꾸면, 맞는 값으로 바꿔 알리고 취소하면 되돌린다', async (condition, label, bars, before, after) => {
  await open()
  add(condition)
  const values = () => ['기간', label].map((name) => field(condition, name).value)
  for (const [i, name] of ['기간', label].entries()) {
    fireEvent.change(field(condition, name), { target: { value: before[i] } })
  }
  expect(values()).toEqual(before)

  await unit(condition, bars)
  expect(values()).toEqual(after)
  expect(note()).toContain(after[1])
  click('취소')
  await waitFor(() => expect(values()).toEqual(before))
  expect(field(condition, `${condition} 봉 단위`).value).toBe('day')
})

test('종목에 갔다 돌아오면 마지막 검색 조건, 정렬, 쪽, 스크롤이 그대로이고, 그동안 방문 기록이 늘지 않는다', async () => {
  await open()
  const visits = window.history.length
  await addRs('70')
  search()
  await screen.findByRole('link', { name: '달빛중공업' })
  await fill('RS', 'RS', '87')
  scrollTo.mockClear()
  search()
  await waitFor(() => expect(searches.at(-1)).toMatchObject({ minRs: 87 }))
  await sortBy('시가총액')
  await expectView(['시가총액▾', '1'])
  await sortBy('시가총액')
  await expectView(['시가총액▴', '1'])
  expect(scrollTo).not.toHaveBeenCalled()
  await goToPage('2')
  await expectView(['시가총액▴', '2'])
  expect(window.history.length).toBe(visits)
  // 검색하지 않은 조건은 돌아오면 사라진다
  add('등락률')

  vi.stubGlobal('scrollY', 700)
  fireEvent.click(screen.getByRole('link', { name: '달빛중공업' }))
  await screen.findByRole('heading', { level: 1, name: '달빛중공업' })
  vi.stubGlobal('scrollY', 0)
  // 표가 아직 없으면 화면이 짧아 브라우저가 그 위치로 내려가지 못한다
  const restored: [number, boolean][] = []
  scrollTo.mockImplementation((_: number, y: number) => restored.push([y, document.querySelector('main table') !== null]))
  fireEvent.click(screen.getByRole('button', { name: '뒤로' }))
  await screen.findByRole('heading', { level: 1, name: '조건 검색' })

  await expectView(['시가총액▴', '2'])
  expect(picked()).toEqual(['RS'])
  expect(field('RS', 'RS').value).toBe('87')
  expect(restored).toEqual([[700, true]])
})

test('정렬, 시장, 날짜, 조건을 바꾸면 1쪽부터 보이고, 검색하지 않은 조건은 쓰지 않는다', async () => {
  await open()
  await addRs()
  search()
  await expectView(['RS▾', '1'])
  await fill('RS', 'RS', '70')

  const steps: [() => unknown, Body][] = [
    [() => sortBy('산업군'), { sort: 'sector', dir: 'asc' }],
    [() => click('코스닥'), { market: 'KOSDAQ' }],
    [() => click('이전 거래일'), { date: '2026-12-23' }],
    [search, { minRs: 70 }],
  ]
  let expected: Body = { minRs: 87 }
  for (const [change, added] of steps) {
    await goToPage('2')
    await waitFor(() => expect(searches.at(-1)?.page).toBe(2))
    const before = searches.length

    await change()
    expected = { ...expected, ...added }
    await waitFor(() => expect(searches.at(-1)).toMatchObject(expected))
    // 새 조건의 2쪽을 잠깐이라도 요청하면 안 된다
    expect(searches.slice(before).map(({ page = 1 }) => page)).toEqual([1])
    await waitFor(() => expect(view().at(-1)).toBe('1'))
  }
})

// 주소의 JSON 모양은 구현이 정하므로, 화면에서 검색해 만든 주소를 쓴다
const searchedParams = async (choose: () => Promise<unknown>) => {
  await open()
  await choose()
  search()
  await waitFor(() => expect(new URLSearchParams(window.location.search).get('q')).toBeTruthy())
  close()
  const params = new URLSearchParams(window.location.search)
  searches = []
  return params
}

test.each<[string, () => Promise<unknown>, (q: string) => string]>([
  ['JSON이 아닌 값', () => addRs(), (q) => q.slice(0, -1)],
  ['null', () => addRs(), () => 'null'],
  ['없는 조건', () => addRs(), () => '{"constructor":{}}'],
  [
    '범위를 벗어난 값 하나',
    async () => {
      add('이동평균선 위')
      await addRs()
    },
    (q) => q.replace('87', '870'),
  ],
  [
    '월봉의 최댓값을 넘는 기간',
    async () => {
      add('양봉, 음봉')
      await unit('양봉, 음봉', '월봉')
      await fill('양봉, 음봉', '기간', '11')
    },
    (q) => q.replace('11', '13'),
  ],
  ['짧은 쪽과 긴 쪽이 같은 골든크로스', async () => add('골든크로스'), (q) => q.replace('60', '20')],
  [
    '목록에 없는 산업군',
    async () => {
      add('산업군')
      await fill('산업군', '산업군', '수처리')
    },
    (q) => q.replace('27', '999'),
  ],
])('주소의 조건에 %s이(가) 있으면 통째로 무시하고 검색하지 않는다', async (_, choose, spoil) => {
  const params = await searchedParams(choose)
  // 고치지 않은 주소는 열자마자 검색해야, 아래에서 검색하지 않은 것이 틀린 값 때문이다
  await open(`/screener?${params}`)
  await waitFor(() => expect(searches).toHaveLength(1))
  close()
  searches = []

  const q = params.get('q')!
  expect(spoil(q)).not.toBe(q)
  params.set('q', spoil(q))
  await open(`/screener?${params}`)
  await screen.findByText(/조건을 고르고 검색을 눌러 주세요/)
  await settle()
  expect(searches).toEqual([])
  screen.getByRole('heading', { name: '고른 조건 없음' })
})

test('산업군 목록을 받지 못해도 주소의 산업군으로 검색하고, 알린 뒤 다시 시도하면 목록을 보여 준다', async () => {
  const params = await searchedParams(async () => {
    add('산업군')
    await fill('산업군', '산업군', '수처리')
  })
  sectorsFail = true
  await open(`/screener?${params}`)

  await waitFor(() => expect(searches[0]).toMatchObject({ sectorId: 27 }))

  await screen.findByText('산업군 목록을 불러오지 못했습니다.')
  sectorsFail = false
  click('다시 시도')
  await within(field('산업군', '산업군')).findByRole('option', { name: '수처리' })
  expect(screen.queryByText('산업군 목록을 불러오지 못했습니다.')).toBeNull()
})

test('조건을 모두 풀거나, 미리 만든 조건이나 봉 단위를 고른 뒤 취소하면 고치기 전 조건으로 돌아간다', async () => {
  await open()
  await addRs()
  add('골든크로스')
  await fill('골든크로스', '긴 이동평균선', '120일선')
  await fill('골든크로스', '짧은 이동평균선', '60일선')
  const cross = () => ['골든크로스 봉 단위', '짧은 이동평균선', '긴 이동평균선'].map((label) => field('골든크로스', label).value)

  const steps: [() => unknown, string][] = [
    [() => click('조건 모두 풀기'), '조건을 모두 풀었습니다.'],
    [() => click('거래량이 터진 양봉'), '고른 조건을 바꿨습니다.'],
    [() => unit('골든크로스', '월봉'), '월봉에는 120개월 평균이 없어 20개월선과 60개월선으로 바꿨습니다.'],
  ]
  for (const [change, notice] of steps) {
    await change()
    await screen.findByText(notice)
    click('취소')
    await waitFor(() => expect(picked()).toEqual(['RS', '골든크로스']))
    expect(field('RS', 'RS').value).toBe('87')
    expect(cross()).toEqual(['day', '60', '120'])
  }
  expect(searches).toEqual([])
})

test('만족하는 종목이 없으면 0종목과 안내를 보여 주고, 봉 단위가 주봉이나 월봉이면 시세 기간도 알린다', async () => {
  answer = () =>
    Response.json({ success: true, asOf: '2026-12-24', data: { totalCount: 0, totalPages: 0, stocks: [] } })
  await open()
  await addRs()
  search()
  await screen.findByText(/모든 조건을 만족하는 종목이 없습니다. 조건을 빼거나 값을 바꿔 보세요./)
  screen.getByText('0종목')
  expect(screen.queryByText(/시세는 2020년 1월부터/)).toBeNull()

  add('이동평균선 위')
  await unit('이동평균선 위', '주봉')
  search()
  await screen.findByText(/시세는 2020년 1월부터 있어, 지난 날짜에서는 주봉이나 월봉이 모자라/)
})

test.each([
  ['맞는 값', { sort: 'marketCap', dir: 'asc', page: '2' }, ['시가총액▴', '2']],
  ['틀린 정렬', { sort: 'constructor', dir: 'asc', page: '2' }, ['RS▾', '2']],
  ['틀린 쪽', { sort: 'marketCap', dir: 'asc', page: '1.5' }, ['시가총액▴', '1']],
  ['마지막을 넘는 쪽', { sort: 'marketCap', dir: 'asc', page: '99' }, ['시가총액▴', '1']],
])('주소의 정렬과 쪽이 %s(%o)이면 틀린 값만 기본값으로 보고 조건은 그대로 쓴다', async (_, values, expected) => {
  const params = await searchedParams(() => addRs())
  for (const [name, value] of Object.entries(values)) params.set(name, value)
  await open(`/screener?${params}`)

  await expectView(expected)
  expect(searches.every(({ minRs }) => minRs === 87)).toBe(true)
  expect(searches.filter(({ sort, page }) => sort === 'constructor' || page === 1.5)).toEqual([])
})

test('늦게 온 이전 결과가 최신 결과를 덮지 않는다', async () => {
  const release: Record<string, () => void> = {}
  answer = (body) =>
    new Promise((resolve) => {
      const market = String(body.market ?? 'ALL')
      release[market] = () => resolve(found(body, market === 'ALL' ? 111 : 222))
    })
  await open()
  await addRs()
  search()
  await waitFor(() => expect(release.ALL).toBeTruthy())
  click('코스닥')
  await waitFor(() => expect(release.KOSDAQ).toBeTruthy())

  release.KOSDAQ()
  await screen.findByText('222종목')
  release.ALL()
  await settle()
  screen.getByText('222종목')
  expect(screen.queryByText('111종목')).toBeNull()
})

test('답을 기다리는 동안 같은 검색을 다시 보내지 않는다', async () => {
  let release = () => {}
  answer = (body) => new Promise((resolve) => (release = () => resolve(found(body))))
  await open()
  await addRs()
  const button = screen.getByRole('button', { name: '조건 1개로 검색' })
  fireEvent.click(button)
  await waitFor(() => expect(searches).toHaveLength(1))
  fireEvent.click(button)
  await settle()
  expect(searches).toHaveLength(1)

  release()
  await screen.findByRole('link', { name: '달빛중공업' })

  // 결과가 있을 때 같은 조건으로 다시 찾는 동안에도 같다. 다시 찾을지, 있는 결과를 그대로 둘지는 정하지 않는다
  search()
  await settle()
  search()
  await settle()
  expect(searches.length).toBeLessThanOrEqual(2)
})

test('JSON이 아닌 429가 오면 자동으로 다시 보내지 않고 잠시 뒤 다시 시도하라고 안내하며, 검색을 누르면 다시 찾는다', async () => {
  answer = () => new Response('<html>429 Too Many Requests</html>', { status: 429 })
  await open()
  await addRs()
  search()
  await screen.findByText(/잠시 (뒤|후).*다시/)
  await settle()
  expect(searches).toHaveLength(1)

  answer = undefined
  search()
  await screen.findByRole('link', { name: '달빛중공업' })
})

const saveAs = (name: string) => {
  click('지금 조건 저장')
  fireEvent.change(screen.getByLabelText('이름'), { target: { value: name } })
  click('저장')
}
// "내 조건"에 보이는 이름. 이름마다 불러오기 버튼과 삭제 버튼이 있다
const myNames = () => {
  screen.getByText('내 조건')
  const names = screen.queryAllByRole('button', { name: / 삭제$/ }).map((x) => x.getAttribute('aria-label')!.replace(/ 삭제$/, ''))
  names.forEach((name) => screen.getByRole('button', { name }))
  return names
}
const stored = () => JSON.parse(localStorage.getItem(SCREENS)!) as unknown
const note = () => document.querySelector('.note > span')!.textContent

// 안내가 6초 뒤 사라지는 것은 toast.test.tsx에서 본다
test('이름을 붙여 저장한 조건은 새로고침한 뒤에도 불러올 수 있고, 삭제를 취소하면 제자리로 돌아온다', async () => {
  await open()
  await addRs()
  saveAs('강한 종목')
  expect(note()).toBe('지금 조건을 저장했습니다.')
  add('이동평균선 위')
  saveAs('추세')
  const both = stored() as unknown[]
  expect(both).toHaveLength(2)

  close()
  await open()
  expect(myNames()).toEqual(['강한 종목', '추세'])
  expect(picked()).toEqual([])
  click('강한 종목')
  expect(picked()).toEqual(['RS'])
  expect(field('RS', 'RS').value).toBe('87')

  click('강한 종목 삭제')
  expect(myNames()).toEqual(['추세'])
  expect(stored()).toEqual([both[1]])
  expect(note()).toBe('내 조건을 삭제했습니다.')
  click('취소')
  expect(myNames()).toEqual(['강한 종목', '추세'])
  expect(stored()).toEqual(both)
})

// 기간과 이동평균선 선택이 없던 때(#198 전)에 저장한 모양이다. 지금 모양에 맞춰 고치지 않는다
test.each<[string, Body, Body, string[]]>([
  ['5일 이내', { interval: 'day', value: '5', side: 'max' }, { max: 5 }, ['5', '']],
  // max를 함께 보내면 전과 다른 종목이 나온다
  ['3개 월봉 이상', { interval: 'month', value: '3', side: 'min' }, { interval: 'month', min: 3 }, ['12', '3']],
])('예전에 저장한 조건과 예전 주소는 같은 뜻으로 열리고, 50일선은 60일선으로 바꿔 알린다(골든크로스 %s)', async (_, cross, sent, shown) => {
  const conds = [
    ['bullishStreak', { interval: 'day', min: '7' }],
    ['risingStreak', { interval: 'month', min: '5' }],
    ['psychology', { interval: 'week', value: '75', side: 'min' }],
    ['rs', { min: '87' }],
    ['gap', { max: '5' }],
    ['aboveMa50', { interval: 'day' }],
    ['goldenCross', { short: '20', long: '60', ...cross }],
  ]
  const expected = {
    bullishStreak: { within: 1, min: 7 },
    risingStreak: { interval: 'month', within: 1, min: 5 },
    psychology: { interval: 'week', within: 1, min: 75 },
    minRs: 87,
    minRsWithin: 1,
    maxGap: 5,
    maxGapWithin: 1,
    aboveMa50: { within: 1, average: 60 },
    goldenCross: { short: 20, long: 60, ...sent },
  }
  const expectOpened = async () => {
    await waitFor(() => expect(searches).toHaveLength(1))
    expect(conditionsOf(searches[0])).toEqual(expected)
    expect(note()).toMatch(/50일선.*60일선/)
    // 비운 "넘은 지"는 1과 같다
    expect(['기간', SINCE].map((label) => field('골든크로스', label).value.replace(/^1$/, ''))).toEqual(shown)
  }

  localStorage.setItem(SCREENS, JSON.stringify([{ name: '예전 조건', conds }]))
  await open()
  expect(myNames()).toEqual(['예전 조건'])
  // 담은 조건이 있으면 "고른 조건을 바꿨습니다"도 함께 알려야 한다
  add('등락률')
  click('예전 조건')
  search()
  await expectOpened()
  close()

  hideToast()
  searches = []
  await open(`/screener?${new URLSearchParams({ q: JSON.stringify(conds) })}`)
  await expectOpened()
})

const RS = ['rs', { min: '87' }]
test.each<[string, unknown, string[]]>([
  [
    '일부 묶음',
    [
      { name: '앞', conds: [RS] },
      null,
      { conds: [RS] },
      { name: 3, conds: [RS] },
      { name: ' ', conds: [RS] },
      { name: '가'.repeat(21), conds: [RS] },
      { name: '조건 없음' },
      { name: '빈 조건', conds: [] },
      { name: '모르는 조건', conds: [RS, ['constructor', {}]] },
      { name: '범위 밖', conds: [['rs', { min: '100' }]] },
      { name: '값 없음', conds: [['rs', null]] },
      { name: '같은 조건 두 번', conds: [RS, RS] },
      { name: '뒤', conds: [RS] },
    ],
    ['앞', '뒤'],
  ],
  ['목록 전체', { name: '앞' }, []],
])('저장된 값 중 %s이(가) 손상되면 그것만 보이지 않고 나머지와 화면은 정상이다', async (_, value, names) => {
  localStorage.setItem(SCREENS, JSON.stringify(value))
  await open()
  expect(myNames()).toEqual(names)

  await addRs('90')
  saveAs('새 조건')
  expect(myNames()).toEqual([...names, '새 조건'])
  click(names.at(-1) ?? '새 조건')
  expect(field('RS', 'RS').value).toBe(names.length > 0 ? '87' : '90')
})

test('삭제를 취소하기 전에 다른 탭에서 저장해 20개가 찼으면, 되돌리지 않고 안내하며 다른 탭의 조건은 남는다', async () => {
  const names = Array.from({ length: 20 }, (_, i) => `조건 ${i + 1}`)
  const save = (list: string[]) => localStorage.setItem(SCREENS, JSON.stringify(list.map((name) => ({ name, conds: [RS] }))))
  save(names)
  await open()
  click('조건 1 삭제')

  const now = [...names.slice(1), '새것']
  save(now)
  fireEvent(window, new StorageEvent('storage', { key: SCREENS, storageArea: localStorage }))
  expect(myNames()).toEqual(now)

  click('취소')
  expect(note()).toBe('20개까지 저장할 수 있습니다. 하나를 삭제한 뒤 저장해 주세요.')
  expect(myNames()).toEqual(now)
  expect(stored()).toEqual(now.map((name) => ({ name, conds: [RS] })))
})

test('저장한 산업군이 목록에서 없어졌으면 검색하지 않고 다시 고르라고 알리며, 고르면 그 산업군으로 검색한다', async () => {
  localStorage.setItem(SCREENS, JSON.stringify([{ name: '옛 산업군', conds: [RS, ['sector', { id: '999' }]] }]))
  await open()
  click('옛 산업군')
  await within(field('산업군', '산업군')).findByRole('option', { name: '수처리' })
  search()
  await screen.findByText('산업군을 하나 골라 주세요.')
  await settle()
  expect(searches).toEqual([])

  await fill('산업군', '산업군', '수처리')
  search()
  await waitFor(() => expect(searches).toHaveLength(1))
  expect(conditionsOf(searches[0])).toEqual({ minRs: 87, minRsWithin: 1, sectorId: 27 })
})

test('브라우저에 저장하지 못하면 새 저장, 덮어쓰기, 삭제 취소 모두 성공 문구 대신 실패를 알리고, 조건은 화면에 남는다', async () => {
  const FAILED = '브라우저에 저장하지 못했습니다. 이 화면을 닫으면 사라집니다.'
  await open()
  await addRs()
  vi.spyOn(Storage.prototype, 'setItem').mockImplementation(() => {
    throw new DOMException('지어낸 오류', 'QuotaExceededError')
  })

  saveAs('첫째')
  expect(note()).toBe(FAILED)
  expect(myNames()).toEqual(['첫째'])
  // 성공했을 때처럼 저장 칸을 닫는다
  expect(screen.queryByRole('textbox', { name: '이름' })).toBeNull()
  expect(localStorage.getItem(SCREENS)).toBeNull()

  click('첫째 삭제')
  expect(note()).not.toBe(FAILED)
  click('취소')
  expect(note()).toBe(FAILED)
  expect(myNames()).toEqual(['첫째'])

  // 앞의 실패 문구가 남아 통과하지 않게 다른 안내로 바꾼 뒤 덮어쓴다
  click('조건 모두 풀기')
  expect(note()).not.toBe(FAILED)
  await addRs('90')
  saveAs('첫째')
  click('덮어쓰기')
  expect(note()).toBe(FAILED)
  click('조건 모두 풀기')
  click('첫째')
  expect(field('RS', 'RS').value).toBe('90')
})
