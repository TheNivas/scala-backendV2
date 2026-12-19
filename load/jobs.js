import http from 'k6/http';
import {check, fail, sleep} from 'k6';
import {Trend} from 'k6/metrics';
const csv = 'row,42\n'.repeat(100000);
const elapsed = new Trend('job_round_trip', true);
export const options = {vus: 2, iterations: 4, summaryTrendStats: ['p(50)','p(95)','p(99)'],
  thresholds: {checks:['rate==1'],http_req_failed:['rate==0']}};
export function setup() {
  const account = {email: __ENV.RUN + '@example.org',displayName:'Load',password:__ENV.PASSWORD};
  const res = http.post(__ENV.URL + '/api/v1/auth/register', JSON.stringify(account),
    {headers:{'Content-Type':'application/json'}});
  if (res.status !== 200) fail('registration failed');
  return res.json('accessToken');
}
export default function (token) {
  const headers = {Authorization: 'Bearer ' + token, 'Content-Type': 'text/csv'};
  const url = __ENV.URL + '/api/v1/jobs';
  check(http.get(__ENV.URL + '/api/v1/me',{headers}), {authenticated: r => r.status === 200});
  function submit(kind,path,data) {
    headers['Idempotency-Key'] = [__ENV.RUN,__VU,__ITER,kind].join('-');
    const response = http.post(path,data,{headers,tags:{name:kind}});
    if (!check(response,{accepted:r => r.status===202})) fail('rejected');
    const id = response.json('id');
    for (let i=0;i<60;i++) {
      sleep(1);
      const job = http.get(url+'/'+id,{headers,tags:{name:'poll'}}).json();
      if (job.state==='COMPLETED') {
        check(job,{records:j => j.processed===100000});
        return id;
      }
      if (job.state==='FAILED') fail('failed job');
    }
    fail('timeout');
  }
  const start = Date.now();
  const source = submit('import',url,csv);
  const target = submit('export',url+'?source='+source,'');
  const out = http.get(url+'/'+target+'/download',{headers,tags:{name:'download'}});
  check(out,{download:r => r.status===200 && r.body.length===800000});
  elapsed.add(Date.now()-start);
}
