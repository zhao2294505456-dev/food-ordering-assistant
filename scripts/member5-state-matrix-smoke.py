"""在已核实的本任务隔离库中，验证状态和角色对管理操作的影响。"""
import argparse, json, secrets, urllib.request, uuid
p=argparse.ArgumentParser(); p.add_argument('--base-url',required=True); a=p.parse_args(); base=a.base_url.rstrip('/')
if base!='http://127.0.0.1:11005': raise SystemExit('仅允许本任务测试端口；运行前仍须核实后端实际连接的隔离库')
def call(path,method='GET',body=None,token=None,key=None):
    h={}; data=None
    if token:h['token']=token
    if key:h['Idempotency-Key']=key
    if body is not None:h['Content-Type']='application/json';data=json.dumps(body,ensure_ascii=False).encode()
    with urllib.request.urlopen(urllib.request.Request(base+path,method=method,headers=h,data=data),timeout=30) as r:return json.load(r)
def ok(x):
    assert x['code']=='200',(x['code'],x.get('msg'))
    return x['data']
stamp=secrets.token_hex(4); password=secrets.token_urlsafe(16)
def user(s):return ok(call('/wx/register','POST',{'account':'m5m_'+s+'_'+stamp,'password':password,'nickname':'矩阵测试'+s}))
owner,member,outsider=user('a'),user('b'),user('c');at,bt,ct=owner['token'],member['token'],outsider['token']
def create():
    group=ok(call('/member/group-orders','POST',{'shopName':'矩阵测试店','demand':'虚构数据','pickupPoint':'虚构地点'},at))
    path='/member/group-orders/'+group['order']['id'];ok(call(path+'/join','POST',{},bt));return path
def state(path,token=at):return ok(call(path+'/management',token=token))
def action(path,name,body,token=at):return call(path+'/management/'+name,'POST',body,token,str(uuid.uuid4()))
def payload(path):return {'expectedVersion':state(path)['version'],'reason':'状态矩阵测试','acknowledgedExternal':True}
def pub(path):return {'expectedVersion':state(path)['version'],'shopName':'矩阵测试店','demand':'更新','pickupPoint':'虚构地点','meituanUrl':'','taobaoUrl':'','deadline':None}
def denied(result,label):assert result['code']=='422',(label,result['code'],result.get('msg'))
def owner_forbidden(path,names):
    for name in names:denied(action(path,name,payload(path)),name)
def member_forbidden(path):
    for name in ('pause','resume','cancel','hide','restore'):
        denied(action(path,name,payload(path),bt),'成员'+name)
    denied(call(path+'/publication','PUT',pub(path),bt,str(uuid.uuid4())),'成员编辑')
    denied(call(path+'/management',token=ct),'非成员读取')
    denied(action(path,'cancel',payload(path),ct),'非成员取消')
def complete_fixture():
    path=create();ok(call(path+'/ready','POST',{},at))
    bill={'expectedVersion':0,'platform':'meituan','actualAmount':2,'orderTail':'TEST','items':[{'userId':owner['id'],'name':'A餐','amount':1},{'userId':member['id'],'name':'B餐','amount':1}],'packaging':[],'discountAmount':0,'deliveryFee':0,'receivingInstructions':'虚构测试'}
    ok(call(path+'/bill','POST',bill,at));ok(call(path+'/bill/confirm','POST',{'version':1},at));ok(call(path+'/bill/confirm','POST',{'version':1},bt))
    ok(call(path+'/bill/transfer','POST',{'version':1,'note':'虚构登记'},bt));ok(call(path+'/bill/receipt','POST',{'version':1,'userId':member['id'],'note':'虚构核对'},at))
    ok(call(path+'/bill/complete','POST',{'version':1},at));return path
open_path=create(); member_forbidden(open_path); owner_forbidden(open_path,['hide'])
assert set(state(open_path)['availableActions']) >= {'publication','pause','cancel'}
paused=ok(action(open_path,'pause',payload(open_path))); assert paused['recruitmentPaused']
assert call(open_path+'/join','POST',{},ct)['code']=='422'
resumed=ok(action(open_path,'resume',payload(open_path))); assert not resumed['recruitmentPaused']
ready=create();ok(call(ready+'/ready','POST',{},at));member_forbidden(ready);owner_forbidden(ready,['pause','resume','hide'])
denied(call(ready+'/publication','PUT',pub(ready),at,str(uuid.uuid4())),'READY编辑')
cancelled=ok(action(ready,'cancel',payload(ready))); assert cancelled['cancelReason']=='状态矩阵测试'
member_forbidden(ready);owner_forbidden(ready,['pause','resume','cancel'])
assert ok(call(ready,token=bt))['order']['status']=='CANCELLED'
hidden=ok(action(ready,'hide',payload(ready)));assert hidden['hiddenForOwner']
restored=ok(action(ready,'restore',payload(ready)));assert not restored['hiddenForOwner'] and ok(call(ready,token=bt))['order']['status']=='CANCELLED'
ordered=create();ok(call(ordered+'/ready','POST',{},at));ok(call(ordered+'/ordered','POST',{'platform':'meituan','actualAmount':5,'orderTail':'TEST'},at))
member_forbidden(ordered);owner_forbidden(ordered,['pause','resume','cancel','hide'])
denied(call(ordered+'/publication','PUT',pub(ordered),at,str(uuid.uuid4())),'ORDERED编辑')
completed=complete_fixture();member_forbidden(completed);owner_forbidden(completed,['pause','resume','cancel'])
denied(call(completed+'/publication','PUT',pub(completed),at,str(uuid.uuid4())),'COMPLETED编辑')
hidden=ok(action(completed,'hide',payload(completed)));assert hidden['hiddenForOwner']
assert ok(call(completed,token=bt))['order']['status']=='COMPLETED'
restored=ok(action(completed,'restore',payload(completed)));assert not restored['hiddenForOwner']
print(json.dumps({'passed':['OPEN暂停恢复及越权','READY限制和取消','CANCELLED隐藏恢复及成员可见','ORDERED禁止取消','COMPLETED隐藏恢复及成员可见','各状态参与者及非成员管理拒绝'],'data':'隔离库合成数据，无真实付款'},ensure_ascii=False))
