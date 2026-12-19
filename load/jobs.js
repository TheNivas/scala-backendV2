import http from 'k6/http';
import {check} from 'k6';
const csv = 'row,42\n'.repeat(100000);
export const options = {vus: 2, iterations: 4, summaryTrendStats: ['p(50)','p(95)','p(99)']};
export default function () {
  const headers = {Authorization: 'Bearer ' + __ENV.ACCESS, 'Content-Type': 'text/csv',
    'Idempotency-Key': __ENV.RUN + '-' + __VU + '-' + __ITER};
  check(http.get(__ENV.URL + '/api/v1/me',{headers}), {authenticated: r => r.status === 200});
  check(http.post(__ENV.URL + '/api/v1/jobs',csv,{headers}), {accepted: r => r.status === 202});
}
