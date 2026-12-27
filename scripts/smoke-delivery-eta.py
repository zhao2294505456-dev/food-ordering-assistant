"""在独立测试数据库的后端运行；仅产生合成测试账号和订单，不进行真实付款。"""
import argparse, json, secrets, time, urllib.request, urllib.error
from datetime import datetime, timedelta, timezone
from pathlib import Path

parser=argparse.ArgumentParser()
parser.add_argument('--base-url',default='http://127.0.0.1:11001')
parser.add_argument('--image',required=True,help='不含个人信息的合成预计送达截图')
args=parser.parse_args()
base=args.base_url.rstrip('/')
def request(path,method='GET',body=None,token=None,expected='200',content_type='application/json'):
    headers={'Content-Type':content_type}
    if token: headers['token']=token
    data=body if isinstance(body,bytes) else None if body is None else json.dumps(body).encode()
    req=urllib.request.Request(base+path,data=data,headers=headers,method=method)
    try:
        with urllib.request.urlopen(req,timeout=90) as response:
            result=json.load(response)
            if '/delivery-eta' in path: assert response.headers.get('Cache-Control')=='no-store'
    except urllib.error.HTTPError as error:
        raise AssertionError((path,error.code)) from error
    assert result['code']==expected,(path,result.get('code'),result.get('msg'))
    return result.get('data')
stamp=str(time.time_ns())[-10:]
password=secrets.token_urlsafe(20)
users=[request('/wx/register','POST',{'account':'eta_'+role+'_'+stamp,'password':password,'nickname':'ETA test '+role}) for role in ['a','b','c']]
a,b,c=[u['token'] for u in users]
def group(platform):
    detail=request('/member/group-orders','POST',{'shopName':'ETA synthetic test','demand':'No real payment','pickupPoint':'Test pickup'},a)
    path='/member/group-orders/'+detail['order']['id']
    request(path+'/join','POST',{},b);request(path+'/ready','POST',{},a)
    request(path+'/ordered','POST',{'platform':platform,'actualAmount':10,'orderTail':'TEST'},a)
    return path
path=group('meituan'); endpoint=path+'/delivery-eta'
assert request(endpoint,token=b)['version']==0
request(endpoint,token=c,expected='422')
boundary='eta-'+secrets.token_hex(8)
image=Path(args.image).read_bytes()
upload=(f'--{boundary}\r\nContent-Disposition: form-data; name="file"; filename="eta-test.png"\r\nContent-Type: image/png\r\n\r\n'.encode()+image+f'\r\n--{boundary}--\r\n'.encode())
mime='multipart/form-data; boundary='+boundary
request(endpoint+'/recognize','POST',upload,b,expected='422',content_type=mime)
recognized=request(endpoint+'/recognize','POST',upload,a,content_type=mime)
print('PASS recognition endpoint; method='+recognized['method']+'; explicit ETA found='+str(bool(recognized['etaStart'])))
now=datetime.now(timezone(timedelta(hours=8))).replace(tzinfo=None,microsecond=0)
start=(recognized['etaStart'] or (now+timedelta(minutes=30)).isoformat()).replace(' ','T')
end=(recognized['etaEnd'] or (now+timedelta(minutes=40)).isoformat()).replace(' ','T')
body={'expectedVersion':0,'etaStart':start,'etaEnd':end,'recognitionId':recognized['recognitionId']}
request(endpoint,'PUT',body,b,expected='422')
saved=request(endpoint,'PUT',body,a)
assert saved['version']==1 and saved['source']=='SCREENSHOT_CONFIRMED'
seen=request(endpoint,token=b)
assert seen['etaStart']==saved['etaStart'] and seen['screenshotAt']
request(endpoint,'PUT',body,a,expected='422')
body['expectedVersion']=1
request(endpoint,'PUT',body,a,expected='422')
request(endpoint+'?version=0','DELETE',token=a,expected='422')
cleared=request(endpoint+'?version=1','DELETE',token=a)
assert not cleared['available'] and cleared['version']==2
manual={'expectedVersion':2,'etaStart':(now+timedelta(minutes=20)).isoformat(),'etaEnd':(now+timedelta(minutes=25)).isoformat()}
assert request(endpoint,'PUT',manual,a)['source']=='MANUAL'
assert request(path,token=b)['order']['status']=='ORDERED'
other=group('taobao')
request(other+'/delivery-eta','PUT',manual,a,expected='422')
print('PASS shared persistence, no-store, outsider rejection, owner-only writes, optimistic versions, single-use recognition, clear and manual source')
print('PASS other platform rejected; order status remains ORDERED; no real transaction')
