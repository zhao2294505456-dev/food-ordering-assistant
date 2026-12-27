"""独立MySQL上的跨模块竞争回归；仅向指定测试后端写入虚构记录。"""
import argparse,concurrent.futures,json,secrets,struct,threading,urllib.request,uuid,zlib
p=argparse.ArgumentParser();p.add_argument('--base-url',required=True);args=p.parse_args();base=args.base_url.rstrip('/')
from urllib.parse import urlsplit
if urlsplit(base).scheme not in ('http','https') or urlsplit(base).hostname not in ('127.0.0.1','localhost','::1'): raise SystemExit('仅允许连接本机隔离测试服务')
def call(path,method='GET',body=None,token=None,k=None,multipart=None):
 h={};data=None
 if token:h['token']=token
 if k:h['Idempotency-Key']=k
 if multipart is not None:
  boundary='m5'+secrets.token_hex(12);h['Content-Type']='multipart/form-data; boundary='+boundary
  data=(f'--{boundary}\r\nContent-Disposition: form-data; name="file"; filename="test.png"\r\nContent-Type: image/png\r\n\r\n'.encode()+multipart+f'\r\n--{boundary}--\r\n'.encode())
 elif body is not None:h['Content-Type']='application/json';data=json.dumps(body,ensure_ascii=False).encode()
 req=urllib.request.Request(base+path,method=method,headers=h,data=data)
 with urllib.request.urlopen(req,timeout=40) as r:return json.load(r)
def ok(result):assert result['code']=='200',result.get('msg');return result.get('data')
password=secrets.token_urlsafe(16);stamp=secrets.token_hex(4)
def user(x):return ok(call('/wx/register','POST',{'account':'race_'+x+'_'+stamp,'password':password,'nickname':'并发测试'+x}))
a,b=user('A'),user('B');at,bt=a['token'],b['token']
def create():return '/member/group-orders/'+ok(call('/member/group-orders','POST',{'shopName':'隔离竞争测试','demand':'仅测试','pickupPoint':'虚构地点'},at))['order']['id']
def ver(path):return ok(call(path+'/management',token=at))['version']
def race(f,g):
 barrier=threading.Barrier(2)
 def run(fn):barrier.wait(timeout=10);return fn()['code']
 with concurrent.futures.ThreadPoolExecutor(max_workers=2) as pool:
  one=pool.submit(run,f);two=pool.submit(run,g);return one.result(),two.result()
def cancel(path,v):return call(path+'/management/cancel','POST',{'expectedVersion':v,'reason':'隔离测试','acknowledgedExternal':True},at,str(uuid.uuid4()))
def join(path):ok(call(path+'/join','POST',{},bt))
# 选餐与发单截止修改：任一串行顺序均不能丢失已提交餐品。
p1=create();join(p1);v=ver(p1)
pub={'expectedVersion':v,'shopName':'隔离竞争测试','demand':'重大变更','pickupPoint':'虚构地点','meituanUrl':'','taobaoUrl':'','deadline':'2099-12-31T18:00:00'}
r=race(lambda:call(p1+'/items','POST',{'name':'并发餐品','quantity':1,'unitPrice':10},bt),lambda:call(p1+'/publication','PUT',pub,at,str(uuid.uuid4())))
assert r in [('200','200'),('200','422')],r
assert any(x['name']=='并发餐品' for x in ok(call(p1,token=bt))['items'])
# 收款码写入与取消必须串行；先写导致管理版本变化，后取消不能用旧版本成功。
p2=create();v=ver(p2)
def png_chunk(kind,data):return struct.pack('>I',len(data))+kind+data+struct.pack('>I',zlib.crc32(kind+data)&0xffffffff)
image=b'\x89PNG\r\n\x1a\n'+png_chunk(b'IHDR',struct.pack('>IIBBBBB',128,128,8,2,0,0,0))+png_chunk(b'IDAT',zlib.compress((b'\0'+b'\xff'*384)*128))+png_chunk(b'IEND',b'')
r=race(lambda:call(p2+'/collection','POST',token=at,multipart=image),lambda:cancel(p2,v))
assert r in [('200','422'),('422','200')],r
# READY下账单发布和取消竞争，结果只能二选一。
p3=create();join(p3);ok(call(p3+'/ready','POST',{},at));v=ver(p3)
bill={'expectedVersion':0,'platform':'meituan','actualAmount':44,'orderTail':'TEST','items':[{'userId':a['id'],'name':'A餐','amount':30},{'userId':b['id'],'name':'B餐','amount':20}],'packaging':[],'discountAmount':10,'deliveryFee':4,'receivingInstructions':'仅测试'}
r=race(lambda:call(p3+'/bill','POST',bill,at),lambda:cancel(p3,v));assert r in [('200','422'),('422','200')],r
# 创建举报与隐藏：ORDERED不可隐藏；举报为已有参与者与管理员私有。
p4=create();join(p4);ok(call(p4+'/ready','POST',{},at));ok(call(p4+'/bill','POST',bill,at));v=ver(p4)
r=race(lambda:call(p4+'/reports','POST',{'billVersion':1,'targetId':b['id'],'reason':'合成测试举报'},at),lambda:call(p4+'/management/hide','POST',{'expectedVersion':v},at,str(uuid.uuid4())))
assert r==('200','422'),r
assert len(ok(call(p4+'/reports',token=bt)))==1
# 取消、隐藏和恢复不得删除其他成员与餐品。
p5=create();join(p5);ok(call(p5+'/items','POST',{'name':'保留餐品','quantity':1,'unitPrice':5},bt));v=ver(p5)
pre=ok(call(p5,token=bt)); assert len(pre['members'])==2 and len(pre['items'])==1
canceled=ok(cancel(p5,v)); hidden=ok(call(p5+'/management/hide','POST',{'expectedVersion':canceled['version']},at,str(uuid.uuid4())))
post=ok(call(p5,token=bt)); assert post['order']['status']=='CANCELLED' and post['members']==pre['members'] and post['items']==pre['items']
restored=ok(call(p5+'/management/restore','POST',{'expectedVersion':hidden['version']},at,str(uuid.uuid4())))
assert ok(call(p5,token=bt))['order']['status']=='CANCELLED'
# 最终结束与隐藏并发：隐藏只允许结束后且持有新版本，旧版本不得越过结单。
p6=create();join(p6);ok(call(p6+'/ready','POST',{},at));ok(call(p6+'/bill','POST',bill,at))
ok(call(p6+'/bill/confirm','POST',{'version':1},at));ok(call(p6+'/bill/confirm','POST',{'version':1},bt))
ok(call(p6+'/bill/transfer','POST',{'version':1,'note':'虚构登记'},bt));ok(call(p6+'/bill/receipt','POST',{'version':1,'userId':b['id'],'note':'虚构核对'},at))
v=ver(p6)
r=race(lambda:call(p6+'/bill/complete','POST',{'version':1},at),lambda:call(p6+'/management/hide','POST',{'expectedVersion':v},at,str(uuid.uuid4())))
assert r==('200','422'),r
assert ok(call(p6,token=bt))['order']['status']=='COMPLETED'
# 两个不同键同版本隐藏只有一次提交；同键重复请求返回同一成功结果。
v=ver(p6)
r=race(lambda:call(p6+'/management/hide','POST',{'expectedVersion':v},at,str(uuid.uuid4())),lambda:call(p6+'/management/hide','POST',{'expectedVersion':v},at,str(uuid.uuid4())))
assert sorted(r)==['200','422'],r
hidden=ok(call(p6+'/management',token=at));assert hidden['hiddenForOwner'] and hidden['version']==v+1
restored=ok(call(p6+'/management/restore','POST',{'expectedVersion':hidden['version']},at,str(uuid.uuid4())))
v=restored['version'];samekey=str(uuid.uuid4());body={'expectedVersion':v}
barrier=threading.Barrier(2)
def hide_same_key():
 barrier.wait(timeout=10)
 return call(p6+'/management/hide','POST',body,at,samekey)
with concurrent.futures.ThreadPoolExecutor(max_workers=2) as pool:
 first=pool.submit(hide_same_key);second=pool.submit(hide_same_key);results=[first.result(),second.result()]
assert all(x['code']=='200' for x in results) and results[0]['data']==results[1]['data'] and results[0]['data']['version']==v+1
assert ok(call(p6,token=bt))['order']['status']=='COMPLETED'
print(json.dumps({'passed':['选餐与截止修改竞争','收款码写入与取消竞争','账单发布与取消竞争','举报创建与隐藏竞争','成员与餐品在隐藏恢复后保留','最终结束与隐藏竞争','不同键与相同键的并发隐藏'],'notice':'均为隔离库合成数据'},ensure_ascii=False))
