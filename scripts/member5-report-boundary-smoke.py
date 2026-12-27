"""仅对本任务隔离库构造历史异常数据，验证举报与管理操作。"""
import argparse,concurrent.futures,json,secrets,subprocess,threading,urllib.request,uuid
p=argparse.ArgumentParser();p.add_argument('--base-url',required=True);p.add_argument('--container',required=True);p.add_argument('--database',required=True);a=p.parse_args()
if (a.base_url.rstrip('/'),a.container,a.database)!=('http://127.0.0.1:11005','campusmember5baseline-db-1','campus_m5_05bd7a73'):raise SystemExit('仅允许本任务隔离环境，运行前须核实服务连接')
base=a.base_url.rstrip('/')
def call(path,method='GET',body=None,token=None,key=None):
 h={};data=None
 if token:h['token']=token
 if key:h['Idempotency-Key']=key
 if body is not None:h['Content-Type']='application/json';data=json.dumps(body,ensure_ascii=False).encode()
 with urllib.request.urlopen(urllib.request.Request(base+path,method=method,headers=h,data=data),timeout=30) as r:return json.load(r)
def ok(x):
 assert x['code']=='200',(x['code'],x.get('msg'))
 return x['data']
def db(query):
 r=subprocess.run(['docker','exec','-i',a.container,'sh','-c','MYSQL_PWD="$MYSQL_ROOT_PASSWORD" mysql --default-character-set=utf8mb4 -uroot --batch --skip-column-names '+a.database],input=query,text=True,encoding='utf-8',capture_output=True,timeout=20)
 if r.returncode:raise RuntimeError('隔离库操作失败')
 return r.stdout.strip()
stamp=secrets.token_hex(4);pwd=secrets.token_urlsafe(16)
def user(s):return ok(call('/wx/register','POST',{'account':'m5gap_'+s+'_'+stamp,'password':pwd,'nickname':'异常边界测试'+s}))
owner,member=user('a'),user('b');at,bt=owner['token'],member['token']
g=ok(call('/member/group-orders','POST',{'shopName':'历史异常测试','demand':'虚构数据','pickupPoint':'虚构地点'},at));gid=str(uuid.UUID(g['order']['id']));path='/member/group-orders/'+gid
ok(call(path+'/join','POST',{},bt));ok(call(path+'/ready','POST',{},at))
bill={'expectedVersion':0,'platform':'meituan','actualAmount':2,'orderTail':'TEST','items':[{'userId':owner['id'],'name':'A餐','amount':1},{'userId':member['id'],'name':'B餐','amount':1}],'packaging':[],'discountAmount':0,'deliveryFee':0,'receivingInstructions':'虚构测试'}
ok(call(path+'/bill','POST',bill,at));report=ok(call(path+'/reports','POST',{'billVersion':1,'targetId':member['id'],'reason':'虚构举报'},at))['report'];rid=str(uuid.UUID(report['id']))
db("UPDATE campus_group_order SET status='OPEN' WHERE id='%s';"%gid)
for status in ('PENDING','PROCESSING'):
 db("UPDATE campus_group_report SET status='%s' WHERE id='%s';"%(status,rid))
 state=ok(call(path+'/management',token=at));assert 'pause' not in state['availableActions']
 body={'expectedVersion':state['version']}
 for token,reason in ((at,'ACTIVE_REPORT'),(bt,'NOT_FOUND_OR_FORBIDDEN')):
  result=call(path+'/management/pause','POST',body,token,str(uuid.uuid4()));assert result['code']=='422' and result['data']['reasonCode']==reason
 after=ok(call(path+'/management',token=at));assert not after['recruitmentPaused'] and after['version']==state['version']
db("UPDATE campus_group_report SET status='PENDING' WHERE id='%s';"%rid)
barrier=threading.Barrier(2)
def run(f):barrier.wait(timeout=10);return f()
with concurrent.futures.ThreadPoolExecutor(max_workers=2) as pool:
 x=pool.submit(run,lambda:call(path+'/management/pause','POST',body,at,str(uuid.uuid4())))
 y=pool.submit(run,lambda:call(path+'/reports/'+rid+'/withdraw','POST',{'version':report['version'],'note':'虚构撤回'},at))
 paused,withdrawn=x.result(),y.result()
assert paused['code']=='422' and paused['data']['reasonCode'] in ('ACTIVE_REPORT','STALE_VERSION') and withdrawn['code']=='200' and withdrawn['data']['report']['status']=='WITHDRAWN' and not ok(call(path+'/management',token=at))['recruitmentPaused']
db("UPDATE campus_group_order SET status='CANCELLED' WHERE id='%s'; UPDATE campus_group_management SET owner_hidden_at=CURRENT_TIMESTAMP WHERE group_id='%s'; UPDATE campus_group_report SET status='PENDING' WHERE id='%s';"%(gid,gid,rid))
for order_status in ('CANCELLED','COMPLETED'):
 for report_status in ('PENDING','PROCESSING'):
  db("UPDATE campus_group_order SET status='%s' WHERE id='%s'; UPDATE campus_group_report SET status='%s' WHERE id='%s';"%(order_status,gid,report_status,rid))
  state=ok(call(path+'/management',token=at));assert 'restore' not in state['availableActions']
  for token,reason in ((at,'ACTIVE_REPORT'),(bt,'NOT_FOUND_OR_FORBIDDEN')):
   result=call(path+'/management/restore','POST',{'expectedVersion':state['version']},token,str(uuid.uuid4()));assert result['code']=='422' and result['data']['reasonCode']==reason
  after=ok(call(path+'/management',token=at));assert after['hiddenForOwner'] and after['version']==state['version']
db("UPDATE campus_group_order SET status='CANCELLED' WHERE id='%s';"%gid)
for token in (at,bt):assert call(path+'/join','POST',{},token)['code']=='422'
db("UPDATE campus_group_management SET owner_hidden_at=NULL WHERE group_id='%s'; UPDATE campus_group_report SET status='PENDING' WHERE id='%s';"%(gid,rid))
state=ok(call(path+'/management',token=at));blocked=call(path+'/management/restore','POST',{'expectedVersion':state['version']},at,str(uuid.uuid4()))
assert blocked['code']=='422' and blocked['data']['reasonCode']=='ACTIVE_REPORT'
db("UPDATE campus_group_report SET status='WITHDRAWN' WHERE id='%s';"%rid)
state=ok(call(path+'/management',token=at));same=ok(call(path+'/management/restore','POST',{'expectedVersion':state['version']},at,str(uuid.uuid4())))
assert not same['hiddenForOwner'] and same['version']==state['version']
print('PASS: 活动举报限制暂停/恢复、越权、撤回竞争及取消后重复加入；仅隔离库合成数据')
