export type Params = Record<string, string | number | boolean | string[] | undefined>

export type ApiResult<T> = { asOf: string; data: T }

type Body<T> =
  | { success: true; asOf: string; data: T }
  | { success: false; error: { code: string; message: string } }

export class ApiError extends Error {
  readonly code: string

  constructor(code: string, message: string) {
    super(message)
    this.name = 'ApiError'
    this.code = code
  }
}

// 서버가 오류로 답한 요청은 다시 보내도 결과가 같으므로 재시도하지 않는다
export function shouldRetry(failureCount: number, error: Error): boolean {
  return failureCount < 3 && error instanceof ApiError && ['NETWORK', 'INVALID_RESPONSE'].includes(error.code)
}

export async function get<T>(path: string, params: Params = {}, signal?: AbortSignal): Promise<ApiResult<T>> {
  const query = new URLSearchParams()
  for (const [name, value] of Object.entries(params)) {
    if (value !== undefined) query.set(name, String(value))
  }

  let text: string
  try {
    const response = await fetch(query.size > 0 ? `${path}?${query}` : path, { signal })
    text = await response.text()
  } catch (error) {
    if (signal?.aborted) throw error
    throw new ApiError('NETWORK', '서버에 연결하지 못했습니다.')
  }

  const body = parse<T>(text)
  if (body?.success === true && typeof body.asOf === 'string' && body.data != null) {
    return { asOf: body.asOf, data: body.data }
  }
  if (body?.success === false && typeof body.error?.code === 'string') {
    throw new ApiError(body.error.code, body.error.message)
  }
  throw new ApiError('INVALID_RESPONSE', '서버 응답을 읽지 못했습니다.')
}

function parse<T>(text: string): Body<T> | null {
  try {
    return JSON.parse(text)
  } catch {
    return null
  }
}
