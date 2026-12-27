"""Run against an explicitly selected isolated development backend; creates labelled test records, no real payments."""
import argparse, json, uuid, urllib.request, concurrent.futures
from pathlib import Path

parser=argparse.ArgumentParser()
parser.add_argument('--base-url',required=True)
parser.add_argument('--ui-state-file')
args=parser.parse_args()
base=args.base_url.rstrip('/')
state_path=None
if args.ui_state_file:
    state_path=Path(args.ui_state_file).resolve()
    runtime=(Path(__file__).resolve().parent.parent/'.runtime').resolve()
    if not state_path.is_relative_to(runtime): parser.error('UI test credentials may only be saved below the ignored .runtime directory')
def call(path,method='GET',body=None,token=None,expected='200',key=None):
    headers={'Content-Type':'application/json'}
    if token: headers['token']=token
    if key: headers['Idempotency-Key']=key
    request=urllib.request.Request(base+path,method=method,headers=headers,data=None if body is None else json.dumps(body).encode())
    with urllib.request.urlopen(request,timeout=15) as response: result=json.load(response)
    assert result['code']==expected,(path,result['code'],result.get('msg'))
    return result.get('data')

actors=[]
for nickname in ['林小满（测试）','周小北（测试）','许小禾（测试）','非成员（测试）']:
    account='pet_'+uuid.uuid4().hex[:12]
    password=uuid.uuid4().hex+'!1'
    profile=call('/wx/register','POST',{'account':account,'password':password,'nickname':nickname})
    actors.append({'account':account,'password':password,**profile})
a,b,c,d=actors
root='/member/group-orders'
notifications='/member/group-notifications'
checks=[]
def create(shop):
    return call(root,'POST',{'shopName':shop,'demand':'灵宠联调测试，无实际购买或付款','pickupPoint':'测试东门'},a['token'])['order']['id']
def rows(actor): return call(notifications,token=actor['token'])['items']
def count(actor,group,type): return sum(n['groupId']==group and n['type']==type for n in rows(actor))
group=create('双宠测试 · 午饭拼单')
path=root+'/'+group
for actor in [b,c]: call(path+'/join','POST',{},actor['token'])
assert count(a,group,'MEMBER_JOINED')==2
call(path+'/join','POST',{},b['token']); assert count(a,group,'MEMBER_JOINED')==2
assert not rows(d)
owner_notice=rows(a)[0]
call(notifications+'/'+str(owner_notice['id'])+'/read','POST',{},d['token'],expected='422')
checks.append('加入去重、非成员无消息、无法标读他人消息')
call(path+'/ready','POST',{},a['token'])
def publication(version):
    return {'expectedVersion':version,'platform':'meituan','actualAmount':30,'orderTail':'TEST',
        'items':[{'userId':actor['id'],'name':'测试餐品','amount':10} for actor in [a,b,c]],
        'packaging':[],'discountAmount':0,'deliveryFee':0,'receivingInstructions':'私有测试说明，不应出现在提醒'}
call(path+'/bill','POST',publication(0),a['token'])
assert count(b,group,'ORDER_AND_BILL_PUBLISHED')==1 and count(b,group,'ORDER_PLACED')==0
call(path+'/bill/dispute','POST',{'version':1,'note':'测试金额异议'},b['token'])
call(path+'/bill/dispute','POST',{'version':1,'note':'测试金额异议'},b['token'])
assert count(a,group,'AMOUNT_DISPUTED')==1
call(path+'/bill','POST',publication(1),a['token'])
assert count(c,group,'BILL_PUBLISHED')==1
for actor in [a,b,c]: call(path+'/bill/confirm','POST',{'version':2},actor['token'])
call(path+'/bill/transfer','POST',{'version':2,'note':'仅测试，无真实转账'},b['token'])
assert count(a,group,'TRANSFER_RECORDED')==1 and count(b,group,'RECEIPT_CONFIRMED')==0
call(path+'/bill/receipt-reject','POST',{'version':2,'userId':b['id'],'note':'测试未收到'},a['token'])
assert count(b,group,'RECEIPT_CONFIRMED')==0
call(path+'/bill/transfer','POST',{'version':2},b['token'])
call(path+'/bill/receipt','POST',{'version':2,'userId':b['id']},a['token'])
assert count(b,group,'RECEIPT_CONFIRMED')==1 and count(c,group,'RECEIPT_CONFIRMED')==0
call(path+'/bill/transfer','POST',{'version':2},c['token'])
call(path+'/bill/receipt','POST',{'version':2,'userId':c['id']},a['token'])
assert count(c,group,'GROUP_COMPLETED')==0
call(path+'/bill/complete','POST',{'version':2},a['token'])
call(path+'/bill/complete','POST',{'version':2},a['token'])
assert count(c,group,'GROUP_COMPLETED')==1
checks.append('直接发账合并下单提醒、改版、异议、补款重登记、对应成员收款确认、发起人最终结束')
cancelled=create('双宠测试 · 已取消拼单')
call(root+'/'+cancelled+'/join','POST',{},b['token'])
management=call(root+'/'+cancelled+'/management',token=a['token'])
body={'expectedVersion':management['version'],'reason':'演示取消，无外部订单','acknowledgedExternal':True,'cancelAndHide':False}
key=str(uuid.uuid4())
call(root+'/'+cancelled+'/management/cancel','POST',body,a['token'],key=key)
call(root+'/'+cancelled+'/management/cancel','POST',body,a['token'],key=key)
assert count(b,cancelled,'ORDER_CANCELLED')==1
checks.append('取消提醒及幂等重试，取消后成员仍能查看')
call(root+'/'+cancelled,token=b['token'])
snapshot=call(notifications,token=a['token'])['latestId']
active=create('双宠测试 · 奶茶拼单')
call(root+'/'+active+'/join','POST',{},b['token'])
call(notifications+'/read-all','POST',{'throughId':snapshot},a['token'])
assert call(notifications+'/summary',token=a['token'])['unreadCount']==1
preview=call(notifications+'/summary',token=a['token'])['latest']
call(notifications+'/'+str(preview['id'])+'/read','POST',{},a['token'])
call(notifications+'/'+str(preview['id'])+'/read','POST',{},a['token'])
assert call(notifications+'/summary',token=a['token'])['unreadCount']==0
assert call('/member/messages/unread-count',token=a['token'])==0
checks.append('全部已读上界保护、逐条已读幂等、私信未读独立')
with concurrent.futures.ThreadPoolExecutor(max_workers=2) as pool:
    futures=[pool.submit(call,root+'/'+active+'/join','POST',{},d['token']) for _ in range(2)]
    for future in futures: future.result()
assert count(a,active,'MEMBER_JOINED')==2
checks.append('并发重复加入只产生一次新成员提醒')
if state_path:
    state_path.parent.mkdir(parents=True,exist_ok=True)
    state_path.write_text(json.dumps({'actors':actors,'activeGroup':active,'billGroup':group,'cancelledGroup':cancelled}),encoding='utf-8')
print(json.dumps({'passed':len(checks),'checks':checks,'notice':'仅创建标记为测试的记录，无实际付款；不输出密码或token'},ensure_ascii=False))
