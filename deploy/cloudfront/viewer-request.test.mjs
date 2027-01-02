// 실행: node --test deploy/cloudfront/*.test.mjs
import assert from 'node:assert/strict'
import { readFile } from 'node:fs/promises'
import { test } from 'node:test'

// 함수 파일에는 export가 없다(CloudFront 형식). 메모리에서만 export를 붙여 불러온다
const source = await readFile(new URL('./viewer-request.js', import.meta.url), 'utf8')
const code = source + '\nexport { handler }\n'
const { handler } = await import('data:text/javascript;base64,' + Buffer.from(code).toString('base64'))

// 예전 비밀번호를 기억한 브라우저가 보내는 헤더(가짜 값)
const REMEMBERED = { value: 'Basic ' + Buffer.from('fake-user:fake-password').toString('base64') }

function viewerRequest(uri, authorization) {
  const headers = { host: { value: 'example.cloudfront.net' } }
  if (authorization !== undefined) headers.authorization = authorization
  return {
    version: '1.0',
    context: { eventType: 'viewer-request' },
    viewer: { ip: '192.0.2.1' },
    request: { method: 'GET', uri, querystring: { x: { value: '1' } }, headers, cookies: {} },
  }
}

for (const [uri, expected] of [
  ['/', '/index.html'],
  ['/stocks/T00001', '/index.html'],
  ['/sectors/1', '/index.html'],
  ['/screener', '/index.html'],
  ['/apis', '/index.html'],
  ['/assets/x.js', '/assets/x.js'],
  ['/favicon.ico', '/favicon.ico'],
  ['/api', '/api'],
  ['/api/stocks/T00001', '/api/stocks/T00001'],
]) {
  test(`비밀번호 없이 통과하고 Authorization은 원본으로 가지 않는다: ${uri} -> ${expected}, 쿼리는 그대로`, async () => {
    for (const authorization of [undefined, REMEMBERED]) {
      const result = await handler(viewerRequest(uri, authorization))
      assert.equal(result.statusCode, undefined, '응답이 아니라 요청을 돌려줘야 한다')
      assert.equal('authorization' in result.headers, false)
      assert.equal(result.uri, expected)
      assert.deepEqual(result.querystring, { x: { value: '1' } })
    }
  })
}
