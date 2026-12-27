"""在任务隔离库制造单订单与幂等行的锁环，检查业务事务被回滚。"""
import argparse, concurrent.futures, json, re, secrets, subprocess, threading, time, urllib.request, uuid
p=argparse.ArgumentParser();p.add_argument('--base-url',required=True);p.add_argument('--container',required=True);p.add_argument('--database',required=True);a=p.parse_args()
if (a.base_url.rstrip('/'),a.container,a.database)!=('http://127.0.0.1:11005','campusmember5baseline-db-1','campus_m5_05bd7a73'):
    raise SystemExit('仅允许本任务指定的测试服务、容器与隔离库；仍须核实服务连接')
base=a.base_url.rstrip('/')
client=['docker','exec','-i',a.container,'sh','-c','MYSQL_PWD="$MYSQL_ROOT_PASSWORD" mysql -uroot --batch --skip-column-names --unbuffered']
def sql(query):
    r=subprocess.run(client,input=query,text=True,encoding='utf-8',capture_output=True,timeout=15)
    if r.returncode:raise RuntimeError('隔离库查询失败: '+r.stderr[:500])
    return r.stdout.strip()
def call(path,method='GET',body=None,token=None,key=None):
    h={};data=None
    if token:h['token']=token
    if key:h['Idempotency-Key']=key
    if body is not None:h['Content-Type']='application/json';data=json.dumps(body,ensure_ascii=False).encode()
    with urllib.request.urlopen(urllib.request.Request(base+path,method=method,headers=h,data=data),timeout=40) as r:return json.load(r)
def ok(x):
    assert x['code']=='200',(x['code'],x.get('msg'))
    return x['data']
stamp=secrets.token_hex(4);password=secrets.token_urlsafe(16)
user=ok(call('/wx/register','POST',{'account':'m5d_'+stamp,'password':password,'nickname':'死锁测试'}));token=user['token'];actor=int(user['id'])
order=ok(call('/member/group-orders','POST',{'shopName':'死锁隔离测试','demand':'仅测试','pickupPoint':'虚构地点'},token))
gid=order['order']['id'];assert re.fullmatch(r'[a-f0-9-]{36}',gid)
path='/member/group-orders/'+gid;before=ok(call(path+'/management',token=token));key=str(uuid.uuid4())
rows=[key]+[str(uuid.uuid4()) for _ in range(128)]
values=','.join(f"({actor},'{item}','{'x'*64}','{{}}')" for item in rows)
proc=subprocess.Popen(client,stdin=subprocess.PIPE,stdout=subprocess.PIPE,stderr=subprocess.PIPE,text=True,encoding='utf-8',bufsize=1)
def close_tx():
    if proc.poll() is not None:return
    try:
        if not proc.stdin.closed:proc.stdin.write('ROLLBACK;\n');proc.stdin.close()
        proc.wait(timeout=10)
    except (ValueError,BrokenPipeError,subprocess.TimeoutExpired):
        if proc.poll() is None:proc.terminate()
        try:proc.wait(timeout=10)
        except subprocess.TimeoutExpired:proc.kill();proc.wait(timeout=10)
def marker(name,timeout):
    found=threading.Event()
    def reader():
        while True:
            line=proc.stdout.readline()
            if not line:return
            if line.strip()==name:found.set();return
    threading.Thread(target=reader,daemon=True).start()
    return found.wait(timeout)
pool=concurrent.futures.ThreadPoolExecutor(max_workers=1)
try:
    proc.stdin.write(f"USE `{a.database}`; SET SESSION innodb_lock_wait_timeout=15; START TRANSACTION; INSERT INTO campus_group_management_idempotency(actor_id,request_key,request_hash,response_json) VALUES {values}; SELECT 'M5_IDEMPOTENCY_HELD';\n");proc.stdin.flush()
    assert marker('M5_IDEMPOTENCY_HELD',15),'未取得合成幂等键锁'
    future=pool.submit(call,path+'/management/pause','POST',{'expectedVersion':before['version']},token,key)
    end=time.monotonic()+15;waits=0
    query=("SELECT COUNT(DISTINCT w.REQUESTING_ENGINE_TRANSACTION_ID) FROM performance_schema.data_lock_waits w JOIN performance_schema.data_locks l ON l.ENGINE_LOCK_ID=w.REQUESTING_ENGINE_LOCK_ID "
       "JOIN performance_schema.events_statements_current s ON s.THREAD_ID=l.THREAD_ID "
       f"WHERE l.OBJECT_SCHEMA='{a.database}' AND l.OBJECT_NAME='campus_group_management_idempotency' AND l.LOCK_DATA LIKE '%{key}%' "
       "AND UPPER(s.SQL_TEXT) LIKE 'INSERT INTO CAMPUS_GROUP_MANAGEMENT_IDEMPOTENCY%' "
       "AND EXISTS (SELECT 1 FROM performance_schema.data_locks h WHERE h.ENGINE_TRANSACTION_ID=w.REQUESTING_ENGINE_TRANSACTION_ID "
       f"AND h.OBJECT_SCHEMA='{a.database}' AND h.OBJECT_NAME='campus_group_management' AND h.LOCK_TYPE='RECORD' AND h.LOCK_MODE LIKE '%X%' AND h.LOCK_DATA LIKE '%{gid}%');")
    while time.monotonic()<end:
        waits=int(sql(query) or 0)
        if waits:break
        time.sleep(.2)
    assert waits>=1,'未观察到已持有管理行写锁的幂等 INSERT 等待'
    proc.stdin.write(f"SELECT id FROM campus_group_order WHERE id='{gid}' FOR UPDATE; SELECT 'M5_ORDER_ACQUIRED';\n");proc.stdin.flush()
    assert marker('M5_ORDER_ACQUIRED',15),'未观测到死锁解除后外部事务获取订单锁'
    result=future.result(timeout=30)
    assert result['code']=='422' and result.get('data',{}).get('reasonCode')=='CONCURRENT_RETRY' and '并发冲突' in result.get('msg',''),('未收到预期的并发冲突提示',result.get('code'),result.get('msg'))
finally:
    close_tx();pool.shutdown(wait=True)
innodb_status=sql('SHOW ENGINE INNODB STATUS;')
assert 'LATEST DETECTED DEADLOCK' in innodb_status and gid in innodb_status,'未找到该合成订单的死锁记录'
after=ok(call(path+'/management',token=token))
assert after['version']==before['version'] and not after['recruitmentPaused'],after
counts=sql(f"SELECT COUNT(*) FROM `{a.database}`.campus_group_management_event WHERE group_id='{gid}' AND action='RECRUITMENT_PAUSED'; SELECT COUNT(*) FROM `{a.database}`.campus_group_management_idempotency WHERE actor_id={actor} AND request_key='{key}';")
assert counts.splitlines()==['0','0'],counts
print(json.dumps({'passed':['观察到持有管理行写锁的业务事务在幂等 INSERT 等待','触发数据库死锁并回滚业务事务','版本、暂停状态、事件及幂等记录均无半状态'],'notice':'仅隔离库随机合成账号与订单'},ensure_ascii=False))
