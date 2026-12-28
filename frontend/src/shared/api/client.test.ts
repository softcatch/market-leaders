import { afterEach, expect, test, vi } from 'vitest'
import { ApiError, get } from './client.ts'

afterEach(() => vi.unstubAllGlobals())

const stubFetch = (impl: typeof fetch) => {
  const mock = vi.fn(impl)
  vi.stubGlobal('fetch', mock)
  return mock
}

const respond = (status: number, body: string) => stubFetch(async () => new Response(body, { status }))

const failure = (promise: Promise<unknown>): Promise<unknown> =>
  promise.then(
    () => expect.fail('오류가 나야 한다'),
    (error: unknown) => error,
  )

test('성공 응답이면 asOf와 data를 함께 돌려준다', async () => {
  respond(200, JSON.stringify({ success: true, asOf: '2026-12-22', data: { stocks: [] } }))

  expect(await get('/api/leaders')).toEqual({ asOf: '2026-12-22', data: { stocks: [] } })
})

test.each([
  [400, 'COMMON-001', '날짜 형식이 올바르지 않습니다.'],
  [404, 'STOCK-001', '종목을 찾을 수 없습니다.'],
])('%i 실패 응답이면 code와 message를 가진 오류가 된다', async (status, code, message) => {
  respond(status, JSON.stringify({ success: false, error: { code, message } }))

  const error = await failure(get('/api/stocks/T99999'))
  expect(error).toBeInstanceOf(ApiError)
  expect(error).toMatchObject({ code, message })
})

test.each([
  ['502 HTML', 502, '<html><body>Bad Gateway</body></html>'],
  ['200 HTML', 200, '<!doctype html><html></html>'],
  ['success가 없는 JSON', 200, '{}'],
  ['null', 200, 'null'],
  ['error가 없는 실패', 500, '{"success":false}'],
])('%s 응답은 INVALID_RESPONSE 오류가 된다', async (_, status, body) => {
  respond(status, body)

  const error = await failure(get('/api/leaders'))
  expect(error).toBeInstanceOf(ApiError)
  expect(error).toMatchObject({ code: 'INVALID_RESPONSE' })
})

test('네트워크 실패는 NETWORK 오류가 된다', async () => {
  stubFetch(async () => {
    throw new TypeError('Failed to fetch')
  })

  const error = await failure(get('/api/leaders'))
  expect(error).toBeInstanceOf(ApiError)
  expect(error).toMatchObject({ code: 'NETWORK' })
})

const rejectOnAbort = (signal: AbortSignal | null | undefined) =>
  new Promise<never>((_, reject) => {
    signal?.addEventListener('abort', () => reject(signal.reason))
  })

test.each<[string, typeof fetch]>([
  ['응답을 기다리는 중', (_, init) => rejectOnAbort(init?.signal)],
  [
    '본문을 읽는 중',
    async (_, init) => {
      const response = new Response()
      const read = () => rejectOnAbort(init?.signal)
      return Object.assign(response, { json: read, text: read })
    },
  ],
])('%s에 취소하면 fetch까지 전달되고 AbortError가 그대로 나온다', async (_, impl) => {
  const fetchMock = stubFetch(impl)
  const controller = new AbortController()

  const result = failure(get('/api/leaders', {}, controller.signal))
  await new Promise((resolve) => setTimeout(resolve))
  expect(fetchMock.mock.calls[0][1]?.signal?.aborted).toBe(false)
  controller.abort()
  expect(fetchMock.mock.calls[0][1]?.signal?.aborted).toBe(true)

  const error = await result
  expect(error).not.toBeInstanceOf(ApiError)
  expect(error).toMatchObject({ name: 'AbortError' })
})

test('undefined만 주소에서 빠지고 0, false, 특수문자는 그대로 전달된다', async () => {
  const fetchMock = respond(200, JSON.stringify({ success: true, asOf: '2026-12-22', data: {} }))

  await get('/api/stocks', { query: '가&나 /?#', maxGap: 0, newHigh: false, date: undefined })

  const url = new URL(String(fetchMock.mock.calls[0][0]), 'http://localhost')
  expect(url.pathname).toBe('/api/stocks')
  expect(url.hash).toBe('')
  expect(Object.fromEntries(url.searchParams)).toEqual({
    query: '가&나 /?#',
    maxGap: '0',
    newHigh: 'false',
  })
})
