import hashlib,os,json,urllib.request as u,secrets,time
def call(path,data=None,token=None):
    headers={'Content-Type':'application/json' if isinstance(data,dict) else 'text/csv','Idempotency-Key':secrets.token_hex(16)}
    if token:headers['Authorization']='Bearer '+token
    if isinstance(data,dict): data=json.dumps(data).encode()
    with u.urlopen(u.Request(os.environ['SMOKE_URL']+path,data,headers),timeout=10) as response:
        print(path,response.status)
        return response.read()
access=json.loads(call('/api/v1/auth/register',dict(email='test@example.org',displayName='Test',password=secrets.token_hex(16))))['accessToken']
call('/api/v1/me',token=access)
sessions=json.loads(call('/api/v1/sessions',token=access))
assert len(sessions)==1 and sessions[0]['current']
def run(path,data):
    loc='/api/v1/jobs/'+json.loads(call(path,data,access))['id']
    for i in range(20):
        state=json.loads(call(loc,token=access))
        if state['state']=='COMPLETED':
            assert state['processed']==2
            return loc
        time.sleep(.25)
    raise RuntimeError(state['state'])
loc=run('/api/v1/jobs',b'a,42\nb,=formula\n')
out=run('/api/v1/jobs?source='+loc.split('/')[-1],b'')
assert call(out+'/download',token=access)==b"a,42\r\nb,'=formula\r\n"
assert b'platform_queued 0.0' in call('/metrics',token=os.environ['METRICS_TOKEN'])
csv=b'a,42\nb,=formula\n'
grant=json.loads(call('/api/v1/uploads/presign',dict(size=len(csv),sha256=hashlib.sha256(csv).hexdigest()),access))
upload=u.Request(grant['url'],csv,{'Content-Type':grant['contentType']},method='PUT')
with u.urlopen(upload,timeout=10) as response:
    assert response.status==201
path='/api/v1/uploads/'+grant['id']
assert call(path,token=access)==csv
run(path+'/import',b'')
print('smoke passed')
