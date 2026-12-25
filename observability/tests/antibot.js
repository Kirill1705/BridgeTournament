import http from 'k6/http'
import { check, fail } from 'k6'

export const options = { vus: 1, iterations: 1, thresholds: { checks: ['rate==1'] } }
const base = 'http://lab-app:8083/api/auth/'
export default function () {
  const session = http.get(base + 'session').json()
  const headers = { 'Content-Type': 'application/json', [session.csrfHeader]: session.csrfToken }
  const user = { surname: 'Проверочный', name: 'Игрок', password: 'local-only' }
  function expect(path, status, body = user) {
    const response = http.post(base + path, JSON.stringify(body), {
      headers, redirects: 0, responseCallback: http.expectedStatuses(status),
    })
    if (!check(response, { [path + ' ' + status]: r => r.status === status &&
      (status !== 429 || Number(r.headers['Retry-After']) > 0) })) fail(path + ' returned ' + response.status)
  }
  expect('register', 200)
  expect('register', 409)
  for (let i = 0; i < 6; i++) expect('register', 429)
  expect('login', 200)
  const invalid = { ...user, password: 'incorrect' }
  expect('login', 401, invalid)
  expect('login', 401, invalid)
  expect('login', 429)
  expect('methods', 200, { surname: user.surname, name: user.name })
  check(http.get(base + 'session'), { 'session preserved': r => !!r.json('profile') })
}
