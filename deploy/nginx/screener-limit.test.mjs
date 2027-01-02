// 실행: node --test deploy/nginx/*.test.mjs (docker가 있어야 한다)
// 실제 Nginx 설정에 가짜 앱을 붙인다. ml193-으로 시작하는 것만 만들고 끝나면 지운다.
import assert from 'node:assert/strict'
import { execFileSync } from 'node:child_process'
import { readFileSync } from 'node:fs'
import http from 'node:http'
import { after, before, test } from 'node:test'
import { setTimeout as sleep } from 'node:timers/promises'

const name = `ml193-${process.pid}`
const SECRET = 'fake-origin-secret'
const APP_MS = 3000 // 가짜 앱이 조건 검색에 답하는 시간
const BODY = '{"fake":1}'
const image = readFileSync(new URL('../compose.yaml', import.meta.url), 'utf8').match(/image: (nginx:\S+)/)[1]
const template = new URL('./default.conf.template', import.meta.url).pathname
const docker = (...args) => execFileSync('docker', args, { encoding: 'utf8', stdio: ['ignore', 'pipe', 'pipe'] }).trim()
let port

const APP = `
printf '%s' 'export default { slow(r) { setTimeout(() => r.return(200, "ok"), ${APP_MS}) } }' > /tmp/app.js
printf '%s' 'load_module modules/ngx_http_js_module.so; events {} http { js_path /tmp; js_import app from app.js;
  server { listen 8080; location = /ready { return 200; } location / { js_content app.slow; } } }' > /tmp/app.conf
exec nginx -c /tmp/app.conf -g 'daemon off;'`

before(async () => {
  docker('network', 'create', name)
  docker('run', '-d', '--name', `${name}-app`, '--network', name, '--network-alias', 'fake-app', image, 'sh', '-c', APP)
  docker('run', '-d', '--name', `${name}-nginx`, '--network', name, '-p', '127.0.0.1::80',
    '-e', 'ORIGIN_SECRET_HEADER=originsecret', '-e', `ORIGIN_SECRET=${SECRET}`, '-e', 'ACTIVE_APP=fake-app',
    '-v', `${template}:/etc/nginx/templates/default.conf.template:ro`, image)
  port = docker('port', `${name}-nginx`, '80').split(':').pop()
  for (let i = 0; ; i++) {
    const status = await send('192.0.2.250').catch((error) => error.code)
    if (status === 200) return
    assert.ok(i < 20, `Nginx와 가짜 앱이 준비되지 않았다: ${status}`)
    await sleep(500)
  }
})

after(() => {
  for (const args of [['rm', '-fv', `${name}-nginx`, `${name}-app`], ['network', 'rm', name]]) {
    try { docker(...args) } catch { /* 준비하다 실패하면 없을 수 있다 */ }
  }
})

function open(ip, length) {
  return http.request({
    host: '127.0.0.1', port, path: '/api/screener', method: 'POST', agent: false,
    headers: { originsecret: SECRET, 'x-forwarded-for': ip, 'content-type': 'application/json', 'content-length': length },
  })
}

function send(ip) {
  return new Promise((resolve, reject) => {
    open(ip, BODY.length)
      .on('response', (response) => response.resume().on('end', () => resolve(response.statusCode)))
      .on('error', reject)
      .end(BODY)
  })
}

const count = (statuses, status) => statuses.filter((each) => each === status).length

test('조건 검색은 본문을 다 받은 뒤에 동시 요청으로 센다', async () => {
  const receiving = [1, 2, 3, 4, 5, 6].map((n) => open(`192.0.2.${n}`, 1000).on('error', () => {}))
  const write = () => receiving.forEach((request) => request.write(' '))
  write()
  const timer = setInterval(write, 1000)
  try {
    await sleep(1000)
    assert.equal(await send('192.0.2.100'), 200)
  } finally {
    clearInterval(timer)
    receiving.forEach((request) => request.destroy())
  }
})

test('본문을 다 받은 조건 검색은 모두 합쳐 4개, 한 사람은 2개까지 동시에 처리한다', async () => {
  const onePerson = await Promise.all([1, 2, 3].map(() => send('198.51.100.1')))
  assert.deepEqual([count(onePerson, 200), count(onePerson, 429)], [2, 1])
  const people = await Promise.all([11, 12, 13, 14, 15, 16].map((n) => send(`198.51.100.${n}`)))
  assert.deepEqual([count(people, 200), count(people, 429)], [4, 2])
})

test('사용자가 연결을 끊어도 앱이 답할 때까지 동시 요청으로 센다', async () => {
  const left = [21, 22, 23, 24].map((n) => open(`198.51.100.${n}`, BODY.length).on('error', () => {}))
  left.forEach((request) => request.end(BODY))
  await sleep(500)
  left.forEach((request) => request.destroy())
  await sleep(500)
  assert.equal(await send('198.51.100.30'), 429)
  await sleep(APP_MS)
  assert.equal(await send('198.51.100.31'), 200)
})
