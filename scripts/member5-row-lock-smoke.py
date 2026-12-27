"""在指定隔离库持有订单行锁，确认真实请求等待后释放并核对串行结果。"""
import argparse, concurrent.futures, json, re, secrets, struct, subprocess, threading, time, urllib.request, uuid, zlib

p=argparse.ArgumentParser();p.add_argument('--base-url',required=True);p.add_argument('--container',required=True);p.add_argument('--database',required=True);a=p.parse_args()
if (a.base_url.rstrip('/'),a.container,a.database)!=('http://127.0.0.1:11005','campusmember5baseline-db-1','campus_m5_05bd7a73'):
    raise SystemExit('仅允许本任务指定测试后端、隔离容器与隔离库；运行前仍须核实后端连接')
base=a.base_url.rstrip('/')
client=['docker','exec','-i',a.container,'sh','-c','MYSQL_PWD="$MYSQL_ROOT_PASSWORD" mysql -uroot --batch --skip-column-names --unbuffered']
def sql(query):
    result=subprocess.run(client,input=query,text=True,encoding='utf-8',capture_output=True,timeout=15)
    if result.returncode: raise RuntimeError('测试库查询失败: '+result.stderr[:500])
    return result.stdout.strip()
def call(path,method='GET',body=None,token=None,key=None,image=None):
    h={};data=None
    if token:h['token']=token
    if key:h['Idempotency-Key']=key
    if image is not None:
        boundary='m5'+secrets.token_hex(12);h['Content-Type']='multipart/form-data; boundary='+boundary
        data=(f'--{boundary}\r\nContent-Disposition: form-data; name="file"; filename="fixture.png"\r\nContent-Type: image/png\r\n\r\n'.encode()+image+f'\r\n--{boundary}--\r\n'.encode())
    elif body is not None:h['Content-Type']='application/json';data=json.dumps(body,ensure_ascii=False).encode()
    with urllib.request.urlopen(urllib.request.Request(base+path,method=method,headers=h,data=data),timeout=45) as r:return json.load(r)
def ok(x):
    assert x['code']=='200',(x['code'],x.get('msg'))
    return x['data']
stamp=secrets.token_hex(4);password=secrets.token_urlsafe(16)
def user(s):return ok(call('/wx/register','POST',{'account':'m5l_'+s+'_'+stamp,'password':password,'nickname':'行锁测试'+s}))
owner,member=user('a'),user('b');at,bt=owner['token'],member['token']
def create():
    group=ok(call('/member/group-orders','POST',{'shopName':'行锁测试','demand':'仅隔离测试','pickupPoint':'虚构地点'},at))
    gid=group['order']['id'];assert re.fullmatch(r'[a-f0-9-]{36}',gid)
    return gid,'/member/group-orders/'+gid
def version(path):return ok(call(path+'/management',token=at))['version']
def close_lock(proc,statement):
    if proc.poll() is not None:return proc.returncode
    try:
        if not proc.stdin.closed:
            proc.stdin.write(statement+';\n');proc.stdin.close()
        return proc.wait(timeout=10)
    except (ValueError,BrokenPipeError,subprocess.TimeoutExpired):
        if proc.poll() is None:proc.terminate()
        try:return proc.wait(timeout=10)
        except subprocess.TimeoutExpired:
            proc.kill();return proc.wait(timeout=10)
def with_locked_row(gid, first, second):
    proc=subprocess.Popen(client,stdin=subprocess.PIPE,stdout=subprocess.PIPE,stderr=subprocess.PIPE,text=True,encoding='utf-8',bufsize=1)
    try:
        proc.stdin.write(f"USE `{a.database}`; START TRANSACTION; SELECT id FROM campus_group_order WHERE id='{gid}' FOR UPDATE; SELECT 'M5_LOCKED';\n");proc.stdin.flush()
        marker=threading.Event()
        def await_marker():
            while True:
                line=proc.stdout.readline()
                if not line:return
                if line.strip()=='M5_LOCKED':marker.set();return
        threading.Thread(target=await_marker,daemon=True).start()
        if not marker.wait(timeout=15):raise RuntimeError('未能取得测试订单行锁')
        pool=concurrent.futures.ThreadPoolExecutor(max_workers=2)
        released=False
        try:
            f1=pool.submit(first);f2=pool.submit(second)
            waits=0;end=time.monotonic()+20
            query=("SELECT COUNT(DISTINCT w.REQUESTING_ENGINE_TRANSACTION_ID) FROM performance_schema.data_lock_waits w JOIN performance_schema.data_locks l "
                "ON l.ENGINE_LOCK_ID=w.REQUESTING_ENGINE_LOCK_ID "
                f"WHERE l.OBJECT_SCHEMA='{a.database}' AND l.OBJECT_NAME='campus_group_order' AND l.LOCK_DATA LIKE '%{gid}%';")
            while time.monotonic()<end:
                waits=int(sql(query) or 0)
                if waits>=2:break
                time.sleep(.2)
            assert waits>=2,'未观测到两个请求同时等待目标订单行锁'
            rc=close_lock(proc,'COMMIT');released=True
            if rc:raise RuntimeError('释放行锁失败: '+proc.stderr.read()[:500])
            return f1.result(timeout=30),f2.result(timeout=30),waits
        finally:
            if not released:close_lock(proc,'ROLLBACK')
            pool.shutdown(wait=True)
    finally:
        if proc.poll() is None:close_lock(proc,'ROLLBACK')

gid,path=create();v=version(path)
cancel={'expectedVersion':v,'reason':'行锁隔离测试','acknowledgedExternal':True}
join_result,cancel_result,waits1=with_locked_row(gid,lambda:call(path+'/join','POST',{},bt),lambda:call(path+'/management/cancel','POST',cancel,at,str(uuid.uuid4())))
detail=ok(call(path,token=at))
observed=(join_result['code'],cancel_result['code'],detail['order']['status'],len(detail['members']))
assert observed in (('200','422','OPEN',2),('422','200','CANCELLED',1)),observed
gid,path=create();v=version(path)
ended=ok(call(path+'/management/cancel','POST',{'expectedVersion':v,'reason':'行锁隔离测试','acknowledgedExternal':True},at,str(uuid.uuid4())))
v=ended['version'];samekey=str(uuid.uuid4());body={'expectedVersion':v}
first,second,waits2=with_locked_row(gid,lambda:call(path+'/management/hide','POST',body,at,samekey),lambda:call(path+'/management/hide','POST',body,at,samekey))
assert first['code']==second['code']=='200' and first['data']==second['data'] and first['data']['version']==v+1
final=ok(call(path+'/management',token=at));assert final['hiddenForOwner'] and final['version']==v+1
event_count=sql(f"SELECT COUNT(*) FROM `{a.database}`.campus_group_management_event WHERE group_id='{gid}' AND action='OWNER_HIDDEN';")
assert event_count=='1',event_count
# 选餐与截止变更：两者排队在同一订单行；无论顺序如何，已提交餐品不能丢失。
gid,path=create();ok(call(path+'/join','POST',{},bt));v=version(path)
publication={'expectedVersion':v,'shopName':'行锁测试','demand':'截止修改','pickupPoint':'虚构地点','meituanUrl':'','taobaoUrl':'','deadline':'2099-12-31T18:00:00'}
selection,edit,w3=with_locked_row(gid,lambda:call(path+'/items','POST',{'name':'行锁餐品','quantity':1,'unitPrice':1},bt),lambda:call(path+'/publication','PUT',publication,at,str(uuid.uuid4())))
assert selection['code']=='200' and edit['code'] in ('200','422') and any(x['name']=='行锁餐品' for x in ok(call(path,token=bt))['items'])
view=ok(call(path+'/management',token=at))
if edit['code']=='200':
    assert view['publication']['demand']=='截止修改' and view['publication']['deadline'].replace(' ','T')=='2099-12-31T18:00:00' and view['version']==v+2
else:
    assert edit.get('data',{}).get('reasonCode')=='STALE_VERSION' and view['publication']['demand']=='仅隔离测试' and view['publication']['deadline'] is None and view['version']==v+1
# 上传收款码与取消：唯一允许的结果是其中一个成功，另一个拒绝。
def chunk(kind,data):return struct.pack('>I',len(data))+kind+data+struct.pack('>I',zlib.crc32(kind+data)&0xffffffff)
image=b'\x89PNG\r\n\x1a\n'+chunk(b'IHDR',struct.pack('>IIBBBBB',128,128,8,2,0,0,0))+chunk(b'IDAT',zlib.compress((b'\0'+b'\xff'*384)*128))+chunk(b'IEND',b'')
gid,path=create();v=version(path);cancel={'expectedVersion':v,'reason':'行锁测试','acknowledgedExternal':True}
upload,stop,w4=with_locked_row(gid,lambda:call(path+'/collection','POST',token=at,image=image),lambda:call(path+'/management/cancel','POST',cancel,at,str(uuid.uuid4())))
assert (upload['code'],stop['code']) in (('200','422'),('422','200'))
status=ok(call(path,token=at))['order']['status'];collection=ok(call(path+'/collection',token=at))['imageDataUrl']
if upload['code']=='200':assert status=='OPEN' and collection.startswith('data:image/png;base64,') and stop.get('data',{}).get('reasonCode')=='STALE_VERSION'
else:assert status=='CANCELLED' and not collection and '结束' in upload.get('msg','')
assert version(path)==v+1
# READY 账单发布与取消：提交方决定最终状态。
bill={'expectedVersion':0,'platform':'meituan','actualAmount':2,'orderTail':'TEST','items':[{'userId':owner['id'],'name':'A餐','amount':1},{'userId':member['id'],'name':'B餐','amount':1}],'packaging':[],'discountAmount':0,'deliveryFee':0,'receivingInstructions':'虚构测试'}
gid,path=create();ok(call(path+'/join','POST',{},bt));ok(call(path+'/ready','POST',{},at));v=version(path)
published,stopped,w5=with_locked_row(gid,lambda:call(path+'/bill','POST',bill,at),lambda:call(path+'/management/cancel','POST',{'expectedVersion':v,'reason':'行锁测试','acknowledgedExternal':True},at,str(uuid.uuid4())))
status=ok(call(path,token=at))['order']['status']
assert (published['code'],stopped['code'],status) in (('200','422','ORDERED'),('422','200','CANCELLED'))
# ORDERED 举报创建与隐藏：举报成功，未完成订单不能隐藏。
gid,path=create();ok(call(path+'/join','POST',{},bt));ok(call(path+'/ready','POST',{},at));ok(call(path+'/bill','POST',bill,at));v=version(path)
reported,hidden,w6=with_locked_row(gid,lambda:call(path+'/reports','POST',{'billVersion':1,'targetId':member['id'],'reason':'虚构举报'},at),lambda:call(path+'/management/hide','POST',{'expectedVersion':v},at,str(uuid.uuid4())))
assert (reported['code'],hidden['code'])==('200','422') and len(ok(call(path+'/reports',token=bt)))==1
# 结单与隐藏：旧版本隐藏不得跨过结单；随后不同键同版本隐藏仅提交一次。
gid,path=create();ok(call(path+'/join','POST',{},bt));ok(call(path+'/ready','POST',{},at));ok(call(path+'/bill','POST',bill,at))
ok(call(path+'/bill/confirm','POST',{'version':1},at));ok(call(path+'/bill/confirm','POST',{'version':1},bt));ok(call(path+'/bill/transfer','POST',{'version':1,'note':'虚构登记'},bt));ok(call(path+'/bill/receipt','POST',{'version':1,'userId':member['id'],'note':'虚构核对'},at));v=version(path)
completed,hidden,w7=with_locked_row(gid,lambda:call(path+'/bill/complete','POST',{'version':1},at),lambda:call(path+'/management/hide','POST',{'expectedVersion':v},at,str(uuid.uuid4())))
assert (completed['code'],hidden['code'])==('200','422') and ok(call(path,token=bt))['order']['status']=='COMPLETED'
assert not ok(call(path+'/management',token=at))['hiddenForOwner']
v=version(path)
left,right,w8=with_locked_row(gid,lambda:call(path+'/management/hide','POST',{'expectedVersion':v},at,str(uuid.uuid4())),lambda:call(path+'/management/hide','POST',{'expectedVersion':v},at,str(uuid.uuid4())))
state=ok(call(path+'/management',token=at));assert sorted((left['code'],right['code']))==['200','422'] and state['version']==v+1 and state['hiddenForOwner']
assert sql(f"SELECT COUNT(*) FROM `{a.database}`.campus_group_management_event WHERE group_id='{gid}' AND action='OWNER_HIDDEN';")=='1'
# 合成历史异常 OPEN + 活动举报：撤回与暂停均被同一订单锁阻塞。
gid,path=create();ok(call(path+'/join','POST',{},bt));ok(call(path+'/ready','POST',{},at));ok(call(path+'/bill','POST',bill,at))
report=ok(call(path+'/reports','POST',{'billVersion':1,'targetId':member['id'],'reason':'虚构异常举报'},at))['report']
rid=str(uuid.UUID(report['id']))
sql(f"UPDATE `{a.database}`.campus_group_order SET status='OPEN' WHERE id='{gid}';")
v=version(path)
pause,withdraw,w9=with_locked_row(gid,lambda:call(path+'/management/pause','POST',{'expectedVersion':v},at,str(uuid.uuid4())),lambda:call(path+'/reports/'+rid+'/withdraw','POST',{'version':report['version'],'note':'虚构撤回'},at))
state=ok(call(path+'/management',token=at))
assert pause['code']=='422' and pause['data']['reasonCode'] in ('ACTIVE_REPORT','STALE_VERSION') and withdraw['code']=='200'
assert withdraw['data']['report']['status']=='WITHDRAWN' and not state['recruitmentPaused'] and state['version']==v+1
print(json.dumps({'passed':['加入与取消','同键并发隐藏','选餐与截止变更','收款码与取消','账单发布与取消','举报创建与隐藏','结单与隐藏','不同键并发隐藏','活动举报撤回与暂停'],'observedDistinctWaiters':[waits1,waits2,w3,w4,w5,w6,w7,w8,w9],'notice':'隔离数据库合成数据，无真实交易'},ensure_ascii=False))
