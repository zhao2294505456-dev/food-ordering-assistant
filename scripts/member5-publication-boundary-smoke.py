"""隔离数据库验证发布字段边界、无效请求无写入以及截止延长。"""
import argparse, datetime, json, secrets, time, urllib.request, uuid
from urllib.parse import urlsplit

p=argparse.ArgumentParser(); p.add_argument('--base-url',required=True); args=p.parse_args(); base=args.base_url.rstrip('/')
if base != 'http://127.0.0.1:11005':
    raise SystemExit('仅允许本任务的本机测试端口；仍需在运行前核实其实际连接的是隔离库')
def call(path, method='GET', body=None, token=None, key=None):
    h={}; data=None
    if token: h['token']=token
    if key: h['Idempotency-Key']=key
    if body is not None: h['Content-Type']='application/json'; data=json.dumps(body,ensure_ascii=False).encode()
    with urllib.request.urlopen(urllib.request.Request(base+path,method=method,headers=h,data=data),timeout=30) as r: return json.load(r)
def ok(result):
    assert result['code']=='200',(result['code'],result.get('msg'))
    return result['data']
stamp=secrets.token_hex(4); pwd=secrets.token_urlsafe(16)
def user(s): return ok(call('/wx/register','POST',{'account':'m5b_'+s+'_'+stamp,'password':pwd,'nickname':'字段测试'+s}))
a,b,c=user('a'),user('b'),user('c'); at,bt,ct=a['token'],b['token'],c['token']
created=ok(call('/member/group-orders','POST',{'shopName':'边界测试','demand':'仅用于测试','pickupPoint':'虚构地点'},at))
path='/member/group-orders/'+created['order']['id']
ok(call(path+'/join','POST',{},bt))
added=ok(call(path+'/items','POST',{'name':'保留餐品','quantity':1,'unitPrice':5},bt))
before=ok(call(path+'/management',token=at)); version=before['version']
valid={'expectedVersion':version,'shopName':'店'*80,'demand':'需'*1000,'pickupPoint':'地'*120,'meituanUrl':'https://dpurl.cn/Ab12','taobaoUrl':'https://e.tb.cn/h.A12?tk=123','deadline':'2099-12-31T18:00:00'}
invalid=[]
for field,value in [('shopName',''),('shopName','店'*81),('demand',''),('demand','需'*1001),('pickupPoint',''),('pickupPoint','地'*121),('meituanUrl','x'*6001),('meituanUrl','https://meituan.com.evil.example/'),('taobaoUrl','http://e.tb.cn/a'),('deadline','2099-02-29T18:00:00'),('deadline','2000-01-01T00:00:00')]:
    body=dict(valid); body[field]=value; invalid.append((field,body))
missing=dict(valid); missing.pop('deadline'); invalid.append(('missing',missing))
extra=dict(valid,ownerId=b['id']); invalid.append(('extra',extra))
for label,body in invalid:
    result=call(path+'/publication','PUT',body,at,str(uuid.uuid4()))
    assert result['code']=='422',(label,result.get('msg'))
    current=ok(call(path+'/management',token=at))
    assert current['version']==before['version'] and current['revision']==before['revision'] and current['publication']==before['publication'],label
changed=ok(call(path+'/publication','PUT',valid,at,str(uuid.uuid4())))
assert changed['publication']['shopName']==valid['shopName'] and changed['pendingConfirmations']==1
assert ok(call(path,token=bt))['items']==added['items']
clear=dict(valid,expectedVersion=changed['version'],shopName='清除测试',demand='清除链接',pickupPoint='地点',meituanUrl='',taobaoUrl='',deadline=None)
cleared=ok(call(path+'/publication','PUT',clear,at,str(uuid.uuid4())))
assert cleared['publication']['meituanUrl']=='' and cleared['publication']['taobaoUrl']=='' and cleared['publication']['deadline'] is None
# 另建短截止拼单，等自然到期后延长；不直接修改数据库时钟或既有数据。
deadline=(datetime.datetime.now(datetime.timezone(datetime.timedelta(hours=8)))+datetime.timedelta(seconds=5)).strftime('%Y-%m-%dT%H:%M:%S')
exp=ok(call('/member/group-orders','POST',{'shopName':'截止测试','demand':'仅用于测试','pickupPoint':'虚构地点','deadline':deadline},at))
ep='/member/group-orders/'+exp['order']['id']
time.sleep(6)
assert call(ep+'/join','POST',{},ct)['code']=='422'
state=ok(call(ep+'/management',token=at))
assert state['expired'] is True
mine=ok(call('/member/group-orders?scope=created',token=at))
assert any(i['id']==exp['order']['id'] and i['expired'] is True for i in mine['items'])
extension={'expectedVersion':state['version'],'shopName':'截止测试','demand':'延长截止','pickupPoint':'虚构地点','meituanUrl':'','taobaoUrl':'','deadline':'2099-12-31T18:00:00'}
ok(call(ep+'/publication','PUT',extension,at,str(uuid.uuid4())))
assert ok(call(ep+'/management',token=at))['expired'] is False
mine=ok(call('/member/group-orders?scope=created',token=at))
assert any(i['id']==exp['order']['id'] and i['expired'] is False for i in mine['items'])
ok(call(ep+'/join','POST',{},ct))
print(json.dumps({'passed':['字段长度边界','危险链接和非法时间','缺字段及额外字段拒绝且快照不变','清除链接和截止','成员餐品保留及重大变更待确认数','自然截止后延长并重新加入'], 'data':'隔离库合成数据'},ensure_ascii=False))
