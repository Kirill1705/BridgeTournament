import http from 'k6/http'
import { check, sleep } from 'k6'

export const options = {
  stages: [{ duration: '10s', target: 4 }, { duration: '25s', target: 8 }, { duration: '5s', target: 0 }],
  thresholds: { http_req_failed: ['rate<0.01'], checks: ['rate>0.99'] },
}
export default function () {
  const response = http.get('http://lab-app:8083/api/auth/session', { redirects: 0 })
  check(response, { 'session endpoint': r => r.status === 200 && !!r.json('csrfToken') })
  sleep(0.25)
}
