"""完成态隐藏/恢复前后对照真实关联记录和举报双方的读取权限。"""
import argparse,atexit,json,secrets,struct,subprocess,urllib.request,uuid,zlib
p=argparse.ArgumentParser();p.add_argument('--base-url',required=True);p.add_argument('--container',required=True);p.add_argument('--database',required=True);a=p.parse_args();base=a.base_url.rstrip('/')
if (base,a.container,a.database)!=('http://127.0.0.1:11005','campusmember5baseline-db-1','campus_m5_05bd7a73'):
    raise SystemExit('仅允许本任务测试服务、容器及隔离库；运行前仍须核实服务连接')
def call(path,method='GET',body=None,token=None,key=None,image=None):
    h={};data=None
    if token:h['token']=token
    if key:h['Idempotency-Key']=key
    if image is not None:
        boundary='m5'+secrets.token_hex(12);h['Content-Type']='multipart/form-data; boundary='+boundary
        data=(f'--{boundary}\r\nContent-Disposition: form-data; name="file"; filename="fixture.png"\r\nContent-Type: image/png\r\n\r\n'.encode()+image+f'\r\n--{boundary}--\r\n'.encode())
    elif body is not None:h['Content-Type']='application/json';data=json.dumps(body,ensure_ascii=False).encode()
    with urllib.request.urlopen(urllib.request.Request(base+path,method=method,headers=h,data=data),timeout=30) as r:return json.load(r)
def ok(x):
    assert x['code']=='200',(x['code'],x.get('msg'))
    return x['data']
def chunk(t,d):return struct.pack('>I',len(d))+t+d+struct.pack('>I',zlib.crc32(t+d)&0xffffffff)
image=b'\x89PNG\r\n\x1a\n'+chunk(b'IHDR',struct.pack('>IIBBBBB',128,128,8,2,0,0,0))+chunk(b'IDAT',zlib.compress((b'\0'+b'\xff'*384)*128))+chunk(b'IEND',b'')
stamp=secrets.token_hex(4);pwd=secrets.token_urlsafe(16)
def user(s):return ok(call('/wx/register','POST',{'account':'m5r_'+s+'_'+stamp,'password':pwd,'nickname':'保留测试'+s}))
owner,member,other=user('a'),user('b'),user('c');at,bt,ct=owner['token'],member['token'],other['token']
# 旧订单可能早于截止表创建，首次编辑也必须持久化截止时间。
legacy = str(uuid.uuid4())
actor = int(owner['id'])
seed = f"""
INSERT INTO campus_group_order(id,owner_id,shop_name,demand,pickup_point)
VALUES ('{legacy}',{actor},'legacy','test','gate');
INSERT INTO campus_group_member(group_id,user_id) VALUES ('{legacy}',{actor});
INSERT INTO campus_group_management(group_id) VALUES ('{legacy}');
"""
result = subprocess.run(['docker','exec','-i',a.container,'sh','-c',
    'MYSQL_PWD="$MYSQL_ROOT_PASSWORD" mysql -uroot '+a.database],
    input=seed,text=True,capture_output=True,timeout=20)
assert result.returncode == 0, '旧订单准备失败'
legacy_path = '/member/group-orders/' + legacy
state = ok(call(legacy_path+'/management',token=at))
assert state['publication']['deadline'] is None
for deadline in ('2099-12-31T18:00:00', None):
    body = dict(state['publication'], expectedVersion=state['version'], deadline=deadline)
    ok(call(legacy_path+'/publication','PUT',body,at,str(uuid.uuid4())))
    state = ok(call(legacy_path+'/management',token=at))
    saved = state['publication']['deadline']
    assert (saved.replace(' ', 'T') if saved else None) == deadline, '旧订单截止时间未持久化'


admin='m5r_adm_'+stamp;admin_password=secrets.token_hex(16)
fixture=f"INSERT INTO `{a.database}`.admin(username,password,nickname,roles,status) VALUES ('{admin}','{admin_password}','fixture','管理员','启用');"
disabled=False
def disable_admin():
    global disabled
    if disabled:return
    where=f"username='{admin}' AND password='{admin_password}' AND nickname='fixture'"
    command=f"UPDATE `{a.database}`.admin SET status='禁用' WHERE {where}; SELECT COUNT(*) FROM `{a.database}`.admin WHERE {where} AND status<>'禁用';"
    result=subprocess.run(['docker','exec','-i',a.container,'sh','-c','MYSQL_PWD="$MYSQL_ROOT_PASSWORD" mysql --default-character-set=utf8mb4 -uroot --batch --skip-column-names'],input=command,text=True,encoding='utf-8',capture_output=True,timeout=20)
    if result.returncode or result.stdout.strip()!='0':raise RuntimeError('无法核实隔离库测试管理员已禁用')
    disabled=True
atexit.register(disable_admin)
db=subprocess.run(['docker','exec','-i',a.container,'sh','-c','MYSQL_PWD="$MYSQL_ROOT_PASSWORD" mysql --default-character-set=utf8mb4 -uroot'],input=fixture,text=True,encoding='utf-8',capture_output=True,timeout=20)
if db.returncode:raise RuntimeError('无法创建隔离库测试管理员')
admin_token=ok(call('/login','POST',{'username':admin,'password':admin_password}))['token']
g=ok(call('/member/group-orders','POST',{'shopName':'保留测试店','demand':'虚构数据','pickupPoint':'虚构地点'},at));path='/member/group-orders/'+g['order']['id']
ok(call(path+'/join','POST',{},bt));ok(call(path+'/join','POST',{},ct))
ok(call(path+'/items','POST',{'name':'保留餐品','quantity':1,'unitPrice':1},bt));ok(call(path+'/collection','POST',token=at,image=image))
ok(call(path+'/ready','POST',{},at))
bill={'expectedVersion':0,'platform':'meituan','actualAmount':2,'orderTail':'TEST','items':[{'userId':owner['id'],'name':'A餐','amount':1},{'userId':member['id'],'name':'B餐','amount':1}],'packaging':[],'discountAmount':0,'deliveryFee':0,'receivingInstructions':'合成测试'}
ok(call(path+'/bill','POST',bill,at))
report=ok(call(path+'/reports','POST',{'billVersion':1,'targetId':member['id'],'reason':'虚构举报'},at))['report']
assert len(ok(call(path+'/reports',token=at)))==1 and len(ok(call(path+'/reports',token=bt)))==1 and ok(call(path+'/reports',token=ct))==[]
for token in (at,bt,ct):ok(call(path+'/bill/confirm','POST',{'version':1},token))
ok(call(path+'/bill/transfer','POST',{'version':1,'note':'虚构登记'},bt));ok(call(path+'/bill/receipt','POST',{'version':1,'userId':member['id'],'note':'虚构核对'},at))
blocked=call(path+'/bill/complete','POST',{'version':1},at)
assert blocked['code']=='422' and '举报' in blocked.get('msg',''),blocked.get('msg')
ok(call(path+'/reports/'+report['id']+'/withdraw','POST',{'version':report['version'],'note':'虚构撤回'},at))
ok(call(path+'/bill/complete','POST',{'version':1},at))
def snapshot():return {'detail':ok(call(path,token=bt)),'bill':ok(call(path+'/bill',token=bt)),'collection':ok(call(path+'/collection',token=bt)),'report':ok(call(path+'/reports',token=bt)),'otherReports':ok(call(path+'/reports',token=ct))}
before=snapshot();assert before['detail']['order']['status']=='COMPLETED' and before['otherReports']==[]
admin_before=ok(call('/platform/group-reports/'+report['id'],token=admin_token))
assert len(before['detail']['members'])==3 and any(x['name']=='保留餐品' for x in before['detail']['items'])
assert before['bill']['bill']['version']==1 and len(before['bill']['shares'])==3 and len(before['bill']['events'])>0
assert before['collection']['imageDataUrl'].startswith('data:image/png;base64,')
assert len(before['report'])==1 and before['report'][0]['report']['id']==report['id'] and before['report'][0]['report']['status']=='WITHDRAWN'
assert {'SUBMITTED','WITHDRAWN'}.issubset({event['action'] for event in before['report'][0]['events']})
state=ok(call(path+'/management',token=at));hidden=ok(call(path+'/management/hide','POST',{'expectedVersion':state['version']},at,str(uuid.uuid4())))
assert hidden['hiddenForOwner'];after=snapshot()
# 隐藏会递增管理版本，其余业务内容及关联记录不能变化。
before['detail']['order'].pop('managementVersion',None);after['detail']['order'].pop('managementVersion',None)
assert after==before
assert ok(call('/platform/group-reports/'+report['id'],token=admin_token))==admin_before
restored=ok(call(path+'/management/restore','POST',{'expectedVersion':hidden['version']},at,str(uuid.uuid4())));assert not restored['hiddenForOwner']
restored_snapshot=snapshot();restored_snapshot['detail']['order'].pop('managementVersion',None);assert restored_snapshot==before
assert ok(call('/platform/group-reports/'+report['id'],token=admin_token))==admin_before
disable_admin()
print(json.dumps({'passed':['旧订单无计划行，新增和清除截止时间','活动举报阻止最终结束','举报双方私有','隐藏恢复前后成员餐品收款码账单举报及事件不变','管理员举报详情保留'],'notice':'隔离库虚构数据，不发生真实支付'},ensure_ascii=False))
