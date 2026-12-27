"""独立库成员5分页、日期和身份边界回归；仅生成合成账号和记录。"""
import argparse, concurrent.futures, json, secrets, urllib.parse, urllib.request, uuid
p=argparse.ArgumentParser(); p.add_argument('--base-url',required=True); args=p.parse_args(); base=args.base_url.rstrip('/')
from urllib.parse import urlsplit
if urlsplit(base).scheme not in ('http','https') or urlsplit(base).hostname not in ('127.0.0.1','localhost','::1'): raise SystemExit('仅允许连接本机隔离测试服务')
def req(path,method='GET',body=None,token=None,key=None):
    headers={'Content-Type':'application/json'}
    if token:headers['token']=token
    if key:headers['Idempotency-Key']=key
    r=urllib.request.Request(base+path,method=method,headers=headers,data=None if body is None else json.dumps(body,ensure_ascii=False).encode())
    with urllib.request.urlopen(r,timeout=40) as resp:return json.load(resp)
password=secrets.token_urlsafe(18); stamp=secrets.token_hex(4)
def register(n):
    x=req('/wx/register','POST',{'account':'p5_'+n+'_'+stamp,'password':password,'nickname':'分页自动测试'+n});assert x['code']=='200';return x['data']
a,b=register('A'),register('B'); token=a['token']; other=b['token']
def create(i,deadline=None):
    body={'shopName':'分页测试店'+str(i),'demand':'合成测试','pickupPoint':'虚构地点','deadline':deadline}
    x=req('/member/group-orders','POST',body,token); assert x['code']=='200',x.get('msg');return x['data']['order']['id']
invalid={'shopName':'日期测试','demand':'合成测试','pickupPoint':'虚构地点','deadline':'2099-02-29T18:00:00'}
assert req('/member/group-orders','POST',invalid,token)['code']=='422'
leap=create('leap','2096-02-29T18:00:00')
x=req('/member/group-orders/'+leap+'/management',token=token)['data'];
pub={'expectedVersion':x['version'],'shopName':'日期测试','demand':'合成测试','pickupPoint':'虚构地点','meituanUrl':'','taobaoUrl':'','deadline':'2099-02-29T18:00:00'}
assert req('/member/group-orders/'+leap+'/publication','PUT',pub,token,str(uuid.uuid4()))['code']=='422'
assert req('/member/group-orders/'+leap+'/management',token=other)['code']=='422'
assert req('/member/group-orders/'+leap+'/management')['code']!='200'
body={'expectedVersion':x['version'],'reason':'越权','acknowledgedExternal':True,'ownerId':a['id']}
assert req('/member/group-orders/'+leap+'/management/cancel','POST',body,other,str(uuid.uuid4()))['code']=='422'
with concurrent.futures.ThreadPoolExecutor(max_workers=6) as pool: ids=list(pool.map(create,range(105)))
ids.append(leap); seen=[]; cursor=None
while True:
    q={'scope':'created','limit':20};
    if cursor:q['cursor']=cursor
    result=req('/member/group-orders?'+urllib.parse.urlencode(q),token=token);assert result['code']=='200',result.get('msg'); data=result['data'];seen += [row['id'] for row in data['items']]
    cursor=data['nextCursor'];
    if not data['hasMore']:break
    assert cursor and len(seen)<500
assert len(seen)==len(set(seen)) and set(ids).issubset(seen),(len(seen),len(ids))
print(json.dumps({'passed':['创建和编辑严格日期校验','非成员、无token、伪造操作者拒绝','超过100条分页无重复遗漏'],'count':len(seen)},ensure_ascii=False))
