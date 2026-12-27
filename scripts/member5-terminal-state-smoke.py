"""在隔离测试库验证取消后的跨模块写入口和既有数据保留。"""
import argparse
import json
import secrets
import struct
import urllib.request
import uuid
import zlib
from urllib.parse import urlsplit

parser = argparse.ArgumentParser()
parser.add_argument('--base-url', required=True)
args = parser.parse_args()
base = args.base_url.rstrip('/')
if base != 'http://127.0.0.1:11005':
    raise SystemExit('仅允许本任务的本机测试端口；仍需在运行前核实其实际连接的是隔离库')

def call(path, method='GET', body=None, token=None, key=None, image=None):
    headers = {}
    if token: headers['token'] = token
    if key: headers['Idempotency-Key'] = key
    data = None
    if image is not None:
        boundary = 'm5' + secrets.token_hex(12)
        headers['Content-Type'] = 'multipart/form-data; boundary=' + boundary
        data = (f'--{boundary}\r\nContent-Disposition: form-data; name="file"; filename="fixture.png"\r\nContent-Type: image/png\r\n\r\n'.encode() + image + f'\r\n--{boundary}--\r\n'.encode())
    elif body is not None:
        headers['Content-Type'] = 'application/json'
        data = json.dumps(body, ensure_ascii=False).encode()
    with urllib.request.urlopen(urllib.request.Request(base + path, data=data, headers=headers, method=method), timeout=30) as response:
        return json.load(response)

def ok(value):
    assert value['code'] == '200', (value['code'], value.get('msg'))
    return value.get('data')

def denied(label, response, expected=None):
    assert response['code'] == '422', (label, response['code'], response.get('msg'))
    if expected: assert expected in response.get('msg', ''), (label, response.get('msg'))
    checked.append(label)

def chunk(kind, value):
    return struct.pack('>I', len(value)) + kind + value + struct.pack('>I', zlib.crc32(kind + value) & 0xffffffff)

image = b'\x89PNG\r\n\x1a\n' + chunk(b'IHDR', struct.pack('>IIBBBBB',128,128,8,2,0,0,0)) + chunk(b'IDAT',zlib.compress((b'\0'+b'\xff'*384)*128)) + chunk(b'IEND',b'')
stamp = secrets.token_hex(4)
password = secrets.token_urlsafe(16)
def user(suffix):
    return ok(call('/wx/register','POST',{'account':'m5t_'+suffix+'_'+stamp,'password':password,'nickname':'终态测试'+suffix}))
owner, member, outsider = user('a'), user('b'), user('c')
at, bt, ct = owner['token'], member['token'], outsider['token']
created = ok(call('/member/group-orders','POST',{'shopName':'终态合成测试','demand':'仅隔离测试','pickupPoint':'虚构地点'},at))
path = '/member/group-orders/' + created['order']['id']
ok(call(path+'/join','POST',{},bt))
added = ok(call(path+'/items','POST',{'name':'保留餐品','quantity':1,'unitPrice':5},bt))
item = added['items'][0]
ok(call(path+'/collection','POST',token=at,image=image))
before = ok(call(path,token=bt))
version = ok(call(path+'/management',token=at))['version']
cancelled = ok(call(path+'/management/cancel','POST',{'expectedVersion':version,'reason':'终态隔离测试','acknowledgedExternal':True},at,str(uuid.uuid4())))
assert cancelled['version'] > version
checked=[]
denied('加入',call(path+'/join','POST',{},ct))
denied('锁单',call(path+'/ready','POST',{},at))
denied('新增餐品',call(path+'/items','POST',{'name':'不可新增','quantity':1,'unitPrice':1},bt),'清单已锁定')
denied('修改餐品',call(path+'/items/'+item['id'],'PUT',{'name':'不可修改','quantity':1,'unitPrice':5,'version':item['version']},bt),'清单已锁定')
denied('删除餐品',call(path+'/items/'+item['id']+'?version='+str(item['version']),'DELETE',token=bt),'清单已锁定')
denied('餐品识别',call(path+'/items/recognize','POST',token=bt,image=image),'清单已锁定')
denied('下单草稿',call(path+'/checkout','PUT',{'expectedVersion':cancelled['version'],'meituanUrl':'','taobaoUrl':'','draftActualAmount':5,'draftOrderTail':'TEST'},at))
denied('下单登记',call(path+'/ordered','POST',{'platform':'meituan','actualAmount':5,'orderTail':'TEST'},at))
bill={'expectedVersion':0,'platform':'meituan','actualAmount':5,'orderTail':'TEST','items':[{'userId':member['id'],'name':'保留餐品','amount':5}],'packaging':[],'discountAmount':0,'deliveryFee':0,'receivingInstructions':'测试'}
denied('发布账单',call(path+'/bill','POST',bill,at),'只读')
denied('账单识别',call(path+'/bill/recognize','POST',token=at,image=image))
for operation in ('confirm','dispute','transfer','receipt','receipt-reject'):
    denied('账单'+operation,call(path+'/bill/'+operation,'POST',{'version':1,'userId':member['id'],'note':'测试'},at),'只读')
denied('最终结束',call(path+'/bill/complete','POST',{'version':1,'note':'测试'},at))
denied('上传收款码',call(path+'/collection','POST',token=at,image=image),'已结束')
denied('删除收款码',call(path+'/collection','DELETE',token=at),'已结束')
after = ok(call(path,token=bt))
assert after['order']['status']=='CANCELLED' and after['members']==before['members'] and after['items']==before['items']
assert ok(call(path+'/collection',token=bt))['imageDataUrl'].startswith('data:image/png;base64,')
print(json.dumps({'rejected':checked,'retained':['成员','餐品','成员可读收款码'], 'limitations':'最终结束也可能因没有账单被拒绝，单凭本项不能证明终态保护', 'data':'隔离库合成数据'},ensure_ascii=False))
