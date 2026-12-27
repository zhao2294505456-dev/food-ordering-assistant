"""成员5隔离开发库接口回归；创建明确标记的合成数据，不发生真实交易。"""
import argparse, concurrent.futures, json, secrets, urllib.request, uuid

p=argparse.ArgumentParser(); p.add_argument('--base-url',required=True); args=p.parse_args(); base=args.base_url.rstrip('/')
from urllib.parse import urlsplit
if urlsplit(base).scheme not in ('http','https') or urlsplit(base).hostname not in ('127.0.0.1','localhost','::1'): raise SystemExit('仅允许连接本机隔离测试服务')

def call(path, method='GET', body=None, token=None, key=None, expected='200'):
    headers={'Content-Type':'application/json'}
    if token: headers['token']=token
    if key: headers['Idempotency-Key']=key
    request=urllib.request.Request(base+path,method=method,headers=headers,data=None if body is None else json.dumps(body,ensure_ascii=False).encode('utf-8'))
    with urllib.request.urlopen(request,timeout=30) as response: result=json.load(response)
    assert result['code']==expected,(path,result.get('code'),result.get('msg'))
    return result.get('data')

def key():return str(uuid.uuid4())
stamp=secrets.token_hex(4); password=secrets.token_urlsafe(16)
users=[call('/wx/register','POST',{'account':f'm5_{x}_{stamp}','password':password,'nickname':'成员5自动测试'+x}) for x in ('A','B','C')]
a,b,c=[x['token'] for x in users]
def create():
    group=call('/member/group-orders','POST',{'shopName':'成员5隔离测试店','demand':'合成测试，不发生交易','pickupPoint':'测试取餐点'},a)
    return '/member/group-orders/'+group['order']['id']
def state(path,token=a):return call(path+'/management',token=token)
def act(path,name,body,token=a,k=None,expected='200'):
    return call(path+'/management/'+name,'POST',body,token,k or key(),expected)
path=create(); initial=state(path); v=initial['version']
pausekey=key(); paused=act(path,'pause',{'expectedVersion':v},k=pausekey)
assert paused['recruitmentPaused']; assert act(path,'pause',{'expectedVersion':v},k=pausekey)==paused
call(path+'/join','POST',{},b,expected='422')
resumed=act(path,'resume',{'expectedVersion':paused['version']})
assert not resumed['recruitmentPaused']; call(path+'/join','POST',{},b)
latest=state(path)
pub={'expectedVersion':latest['version'],'shopName':'成员5变更店','demand':'重大变更后需要确认','pickupPoint':'测试取餐点','meituanUrl':'','taobaoUrl':'','deadline':'2099-12-31T18:00:00'}
changed=call(path+'/publication','PUT',pub,a,key()); assert changed['pendingConfirmations']==1
call(path+'/ready','POST',{},a,expected='422')
call(path+'/publication','PUT',pub,b,key(),expected='422')
confirmed=act(path,'confirm',{'expectedRevision':changed['revision']},token=b)
assert confirmed['confirmedByMe'] and confirmed['pendingConfirmations']==0
call(path+'/ready','POST',{},a)
latest=state(path); cancelkey=key(); body={'expectedVersion':latest['version'],'reason':'自动化测试取消','acknowledgedExternal':True}
canceled=act(path,'cancel',body,k=cancelkey); assert act(path,'cancel',body,k=cancelkey)==canceled
assert call(path,token=b)['order']['status']=='CANCELLED'
err=act(path,'cancel',{'expectedVersion':canceled['version'],'reason':'重复取消','acknowledgedExternal':True},expected='422'); assert err['reasonCode']=='INVALID_STATE'
call(path+'/items','POST',{'name':'不应写入','quantity':1,'unitPrice':1},b,expected='422')
act(path,'cancel',body,token=b,expected='422')
hidden=act(path,'hide',{'expectedVersion':canceled['version']}); assert hidden['hiddenForOwner']
assert call(path,token=b)['order']['status']=='CANCELLED'
restored=act(path,'restore',{'expectedVersion':hidden['version']}); assert not restored['hiddenForOwner']
assert call(path,token=a)['order']['status']=='CANCELLED'
act(path,'resume',{'expectedVersion':restored['version']},expected='422')
page=call('/member/group-orders?scope=created&limit=20',token=a); assert 'items' in page
second=create(); call(second+'/join','POST',{},b); call(second+'/ready','POST',{},a)
call(second+'/ordered','POST',{'platform':'meituan','actualAmount':20,'orderTail':'TEST'},a)
err=act(second,'cancel',{'expectedVersion':state(second)['version'],'reason':'已下单不能取消','acknowledgedExternal':True},expected='422'); assert err['reasonCode']=='EXTERNAL_ORDER_RECORDED'
third=create(); version=state(third)['version']; racekey=key()
with concurrent.futures.ThreadPoolExecutor(max_workers=2) as pool:
    results=list(pool.map(lambda _:act(third,'pause',{'expectedVersion':version},k=racekey),range(2)))
assert results[0]==results[1] and results[0]['version']==version+1
act(third,'resume',{'expectedVersion':results[0]['version']},k=racekey,expected='422')
# 发布编辑、旧详情和旧草稿交错：不得覆盖较新发布信息。
fourth=create(); before_detail=call(fourth,token=a); before=state(fourth)
newpub={'expectedVersion':before['version'],'shopName':'新快照店','demand':'新快照需求','pickupPoint':'新取餐点','meituanUrl':'','taobaoUrl':'','deadline':None}
missing={k:v for k,v in newpub.items() if k!='deadline'}
call(fourth+'/publication','PUT',missing,a,key(),expected='422')
updated=call(fourth+'/publication','PUT',newpub,a,key()); assert updated['publication']['shopName']=='新快照店'
old_checkout={'meituanUrl':'','taobaoUrl':'','draftActualAmount':3,'draftOrderTail':'old','expectedVersion':before_detail['order']['managementVersion']}
err=call(fourth+'/checkout','PUT',old_checkout,a,expected='422'); assert err['reasonCode']=='STALE_VERSION'
old_checkout.pop('expectedVersion'); call(fourth+'/checkout','PUT',old_checkout,a,expected='422')
assert call(fourth,token=a)['order']['shopName']=='新快照店'
# 同一版本的两个编辑并发只能有一个提交。
fifth=create(); fv=state(fifth)['version']
def edit(name):
    data={'expectedVersion':fv,'shopName':name,'demand':'并发测试','pickupPoint':'测试点','meituanUrl':'','taobaoUrl':'','deadline':None}
    headers={'Content-Type':'application/json','token':a,'Idempotency-Key':key()}
    req=urllib.request.Request(base+fifth+'/publication',method='PUT',headers=headers,data=json.dumps(data,ensure_ascii=False).encode())
    with urllib.request.urlopen(req,timeout=30) as response:return json.load(response)['code']
with concurrent.futures.ThreadPoolExecutor(max_workers=2) as pool: codes=list(pool.map(edit,['并发店一','并发店二']))
assert sorted(codes)==['200','422'],codes
# 加入与取消并发：无论谁先提交，都不能产生取消后新增成员。
sixth=create(); sv=state(sixth)['version']; payload={'expectedVersion':sv,'reason':'并发取消','acknowledgedExternal':True}
def raw(path,method,body,token,k=None):
    h={'Content-Type':'application/json','token':token}
    if k:h['Idempotency-Key']=k
    req=urllib.request.Request(base+path,method=method,headers=h,data=json.dumps(body).encode())
    with urllib.request.urlopen(req,timeout=30) as response:return json.load(response)['code']
with concurrent.futures.ThreadPoolExecutor(max_workers=2) as pool:
    f1=pool.submit(raw,sixth+'/join','POST',{},c); f2=pool.submit(raw,sixth+'/management/cancel','POST',payload,a,key()); race=(f1.result(),f2.result())
assert race in [('200','422'),('422','200')],race
# 不同订单并发复用同一用户幂等键：唯一约束失败的事务不得留下暂停状态。
seventh,eighth=create(),create();v1,v2=state(seventh)['version'],state(eighth)['version'];shared=key()
with concurrent.futures.ThreadPoolExecutor(max_workers=2) as pool:
    f1=pool.submit(raw,seventh+'/management/pause','POST',{'expectedVersion':v1},a,shared)
    f2=pool.submit(raw,eighth+'/management/pause','POST',{'expectedVersion':v2},a,shared)
    codes=(f1.result(),f2.result())
assert sorted(codes)==['200','422'],codes
states=(state(seventh),state(eighth));assert sum(1 for x in states if x['recruitmentPaused'])==1
assert sorted(x['version'] for x in states)==sorted([v1,v2+1]),states
# 单人OPEN一次确认原子取消并隐藏；恢复仅改变本人可见性。
solo=create();sv=state(solo)['version']; hidden=act(solo,'hide',{'expectedVersion':sv,'reason':'单人测试','acknowledgedExternal':True,'cancelAndHide':True})
assert hidden['hiddenForOwner'] and call(solo,token=a)['order']['status']=='CANCELLED'
restored=act(solo,'restore',{'expectedVersion':hidden['version']});assert not restored['hiddenForOwner'] and call(solo,token=a)['order']['status']=='CANCELLED'
print(json.dumps({'passed':['暂停及恢复招募与幂等','重大变更成员确认及越权','取消后保护与隐藏恢复','单人原子取消隐藏','已下单不可取消','同键并发与不同订单回滚','旧草稿和缺失字段拒绝','双编辑及加入取消竞争'], 'testData':'仅隔离开发库的合成账号和订单，无真实交易'},ensure_ascii=False,indent=2))
