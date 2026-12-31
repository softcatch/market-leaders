// 실행: node --test deploy/cloudfront/*.test.mjs
import assert from 'node:assert/strict'
import { createHash } from 'node:crypto'
import { readFile } from 'node:fs/promises'
import { test } from 'node:test'

const PLACEHOLDER = '__AUTH_SHA256__'
const basic = (user, password) => 'Basic ' + Buffer.from(`${user}:${password}`).toString('base64')
const sha256 = (text) => createHash('sha256').update(text).digest('hex')

// 가짜 사용자와 비밀번호
const RIGHT = basic('fake-user', 'fake-password')
const WRONG = basic('fake-user', 'wrong-password')

// 함수 파일에는 export가 없다(CloudFront 형식). 메모리에서만 해시를 넣고 export를 붙여 불러온다
async function load(hash) {
  const source = await readFile(new URL('./viewer-request.js', import.meta.url), 'utf8')
  assert.ok(source.includes(PLACEHOLDER), `${PLACEHOLDER} 자리 표시가 있어야 한다`)
  const code = source.replaceAll(PLACEHOLDER, hash) + '\nexport { handler }\n'
  return (await import('data:text/javascript;base64,' + Buffer.from(code).toString('base64'))).handler
}

function viewerRequest(uri, authorization, querystring = {}) {
  const headers = { host: { value: 'example.cloudfront.net' } }
  if (authorization !== undefined) headers.authorization = authorization
  return {
    version: '1.0',
    context: { eventType: 'viewer-request' },
    viewer: { ip: '192.0.2.1' },
    request: { method: 'GET', uri, querystring, headers, cookies: {} },
  }
}

function assertDenied(result) {
  assert.equal(result.statusCode, 401)
  assert.match(result.headers['www-authenticate'].value, /^Basic /)
  assert.equal(result.headers['cache-control'].value, 'no-store')
}

function assertPassed(result) {
  assert.equal(result.statusCode, undefined, '응답이 아니라 요청을 돌려줘야 한다')
  assert.equal('authorization' in result.headers, false, '비밀번호가 원본으로 가면 안 된다')
}

for (const uri of ['/stocks/T00001', '/api/stocks/T00001']) {
  test(`비밀번호가 없거나 틀리면 401이고 맞으면 비밀번호를 지우고 통과한다: ${uri}`, async () => {
    const handler = await load(sha256(RIGHT))
    assertDenied(await handler(viewerRequest(uri)))
    assertDenied(await handler(viewerRequest(uri, { value: WRONG })))
    assertPassed(await handler(viewerRequest(uri, { value: RIGHT })))
  })
}

test('자리 표시를 바꾸지 않으면 어떤 값도 통과하지 못한다', async () => {
  const handler = await load(PLACEHOLDER)
  assertDenied(await handler(viewerRequest('/')))
  for (const value of ['', RIGHT, PLACEHOLDER, `Basic ${PLACEHOLDER}`, sha256(PLACEHOLDER)]) {
    assertDenied(await handler(viewerRequest('/', { value })))
  }
})

test('빈 값의 해시를 잘못 넣어도 헤더가 없으면 401이다', async () => {
  const handler = await load(sha256(''))
  assertDenied(await handler(viewerRequest('/')))
})

test('Authorization이 여러 개면 틀린 값만으로 통과하지 못하고, 통과하면 모두 지운다', async () => {
  const handler = await load(sha256(RIGHT))
  const many = (...values) => ({ value: values[0], multiValue: values.map((value) => ({ value })) })
  assertDenied(await handler(viewerRequest('/', many(WRONG, WRONG))))
  // 맞는 값이 섞였을 때 막을지는 정해지지 않았다. 통과시킨다면 남는 값이 없어야 한다
  for (const mixed of [many(RIGHT, WRONG), many(WRONG, RIGHT)]) {
    const result = await handler(viewerRequest('/', mixed))
    if (result.statusCode === undefined) assertPassed(result)
    else assertDenied(result)
  }
})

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
  test(`원본으로 보내는 주소: ${uri} -> ${expected}, 쿼리는 그대로`, async () => {
    const handler = await load(sha256(RIGHT))
    const result = await handler(viewerRequest(uri, { value: RIGHT }, { x: { value: '1' } }))
    assertPassed(result)
    assert.equal(result.uri, expected)
    assert.deepEqual(result.querystring, { x: { value: '1' } })
  })
}
