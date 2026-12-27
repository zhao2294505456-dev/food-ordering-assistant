"""隔离库管理员、非成员和禁用账号权限回归，不输出账号或凭据。"""
import argparse,atexit,json,re,secrets,subprocess,urllib.request,uuid
p=argparse.ArgumentParser();p.add_argument('--base-url',required=True);p.add_argument('--database',required=True);p.add_argument('--container',required=True);a=p.parse_args()
if not re.fullmatch(r'campus_m5_[a-f0-9]{8}',a.database) or a.container!='campusmember5baseline-db-1':raise SystemExit('仅允许指定本任务隔离库')
from urllib.parse import urlsplit
if urlsplit(a.base_url).scheme not in ('http','https') or urlsplit(a.base_url).hostname not in ('127.0.0.1','localhost','::1'): raise SystemExit('仅允许连接本机隔离测试服务')
def db(sql):
 r=subprocess.run(['docker','exec','-i',a.container,'sh','-c','MYSQL_PWD="$MYSQL_ROOT_PASSWORD" mysql --default-character-set=utf8mb4 -u root '+a.database],input=sql.encode(),capture_output=True)
 if r.returncode:raise RuntimeError('test fixture SQL failed')
 return r.stdout.decode('utf-8')
def req(path,method='GET',body=None,token=None,key=None):
 h={'Content-Type':'application/json'}
 if token:h['token']=token
 if key:h['Idempotency-Key']=key
 x=urllib.request.Request(a.base_url.rstrip('/')+path,method=method,headers=h,data=None if body is None else json.dumps(body).encode())
 with urllib.request.urlopen(x,timeout=20) as r:return json.load(r)
stamp=secrets.token_hex(4);pw=secrets.token_hex(12);admin='m5adm_'+stamp;public_admin='m5pub_'+stamp
assert db("SELECT COUNT(*) FROM admin WHERE username IN ('%s','%s')"%(admin,public_admin)).strip().splitlines()[-1:]==['0']
disabled=False
def disable_admin():
 global disabled
 if disabled:return
 where="((username='%s' AND password='%s' AND nickname='测试管理员') OR username='%s')"%(admin,pw,public_admin)
 output=db("UPDATE admin SET status='禁用' WHERE "+where+"; SELECT COUNT(*) FROM admin WHERE "+where+" AND status<>'禁用';")
 if output.strip().splitlines()[-1:]!=['0']:raise RuntimeError('test admin disable verification failed')
 disabled=True
atexit.register(disable_admin)
u=req('/wx/register','POST',{'account':'m5auth_'+stamp,'password':pw,'nickname':'权限测试'})['data'];t=u['token']
db("INSERT INTO admin(username,password,nickname,roles,status) VALUES ('%s','%s','测试管理员','管理员','启用')"%(admin,pw))
login=req('/login','POST',{'username':admin,'password':pw});assert login['code']=='200';admin_token=login['data']['token']
assert req('/platform/group-reports',token=admin_token)['code']=='200'
group=req('/member/group-orders','POST',{'shopName':'权限测试','demand':'仅测试','pickupPoint':'虚构地点'},t)['data']['order']['id'];path='/member/group-orders/'+group
assert req(path+'/management',token=admin_token)['code']!='200'
assert req(path+'/management',token='invalid')['code']!='200'
assert req(path+'/collection',token=admin_token)['code']!='200'
public_result=req('/register','POST',{'username':public_admin,'password':pw,'nickname':'public_fixture','roles':'管理员','status':'启用'})
assert public_result['code']=='422' and '不开放' in public_result.get('msg','')
assert db("SELECT COUNT(*) FROM admin WHERE username='%s'"%public_admin).strip().splitlines()[-1:] == ['0']
db("UPDATE user SET status='禁用' WHERE id=%d"%u['id'])
assert req(path+'/management',token=t)['code']!='200'
disable_admin()
assert req('/platform/group-reports',token=admin_token)['code']!='200'
print('PASS: admin token rejected by member APIs; invalid token, disabled user, and public admin registration rejected')
