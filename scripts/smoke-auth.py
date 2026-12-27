"""Authentication regression against a loopback backend and an isolated DEMO database.

Never run against a real-user database. Does not send real SMS. Keeps marked test data.
"""
import argparse
import concurrent.futures
import json
import time
import urllib.error
import urllib.parse
import urllib.request
import uuid

parser = argparse.ArgumentParser()
parser.add_argument('--base-url', default='http://127.0.0.1:1102')
parser.add_argument('--isolated-test-db', required=True, help='Must start with campus_auth_ui_test_')
args = parser.parse_args()
base = args.base_url.rstrip('/')
assert urllib.parse.urlparse(base).hostname in ('127.0.0.1', 'localhost'), 'Loopback only'
assert args.isolated_test_db.startswith('campus_auth_ui_test_'), 'Isolated database required'

def call(path, data=None, token=None):
    headers = {'Content-Type': 'application/json'}
    if token:
        headers['token'] = token
    request = urllib.request.Request(base + path, data=None if data is None else json.dumps(data).encode(), headers=headers)
    try:
        with urllib.request.urlopen(request, timeout=20) as response:
            return json.load(response)
    except urllib.error.HTTPError as error:
        return json.load(error)

def ok(result):
    assert result.get('code') == '200', result.get('msg')
    return result['data']

def rejected(result):
    assert result.get('code') != '200', 'Unexpected success'

assert ok(call('/wx/phone/config'))['mode'] == 'demo', 'DEMO mode required; abort before writes'
tag = uuid.uuid4().hex[:10]
password = 'AuthTest_' + tag
phone = '139' + str(int(tag, 16) % 100000000).zfill(8)
bind_phone = '138' + phone[3:]
account = 'auth_' + tag
checks = []

old = ok(call('/wx/register', {'account': account, 'password': password}))
assert old['nickname'].startswith('拼单同学')
rejected(call('/wx/register', {'account': account, 'password': password}))
rejected(call('/wx/login', {'account': account, 'password': 'wrong-password'}))
logged = ok(call('/wx/login', {'account': account, 'password': password}))
assert logged['id'] == old['id']
checks.append('account registration / generated nickname / duplicate rejection / password login')

race_account = 'race_' + tag
with concurrent.futures.ThreadPoolExecutor(max_workers=4) as executor:
    results = list(executor.map(lambda _: call('/wx/register', {'account': race_account, 'password': password}), range(4)))
assert sum(row['code'] == '200' for row in results) == 1
assert all(row['code'] in ('200', '422') for row in results), results
checks.append('concurrent duplicate registration creates exactly one identity')

rejected(call('/wx/phone/send', {'phone': phone, 'consent': False}))
rejected(call('/wx/phone/send', {'phone': '123', 'consent': True}))
sent = ok(call('/wx/phone/send', {'phone': phone, 'consent': True}))
assert sent['expiresIn'] == 300 and sent['retryAfter'] == 60
rejected(call('/wx/phone/send', {'phone': phone, 'consent': True}))
verify = {'phone': phone, 'challengeId': sent['challengeId'], 'code': sent['demoCode'], 'consent': True}
rejected(call('/wx/phone/login', {**verify, 'consent': False}))
wrong_code = '000000' if sent['demoCode'] != '000000' else '111111'
rejected(call('/wx/phone/login', {**verify, 'code': wrong_code}))
new = ok(call('/wx/phone/login', verify))
assert new['phoneVerified'] and new['id'] != old['id']
rejected(call('/wx/phone/login', verify))
checks.append('phone registration / consent / wrong code / cooldown / expiry metadata / replay')

group = ok(call('/member/group-orders', {
    'shopName': '[AUTH TEST] ' + tag, 'demand': 'Independent authentication regression', 'pickupPoint': 'Test pickup'
}, old['token']))
group_id = group['order']['id'] if 'order' in group else group['id']
binding = ok(call('/member/auth/phone/send', {'phone': bind_phone, 'consent': True}, old['token']))
binding_data = {'phone': bind_phone, 'challengeId': binding['challengeId'], 'code': binding['demoCode'], 'consent': True}
rejected(call('/wx/phone/login', binding_data))
bound = ok(call('/member/auth/phone/bind', binding_data, old['token']))
assert bound['id'] == old['id'] and bound['nickname'] == old['nickname']
assert ok(call('/member/auth/phone', token=bound['token']))['verified']
ok(call('/member/group-orders/' + str(group_id), token=bound['token']))
rejected(call('/member/auth/phone/send', {'phone': bind_phone, 'consent': True}, new['token']))
rejected(call('/member/auth/phone'))
rejected(call('/member/group-orders/' + str(group_id), token=new['token']))
checks.append('binding preserves user / nickname / historical group; conflicts and non-members rejected')
print(json.dumps({'completed': checks, 'waiting': '60-second real resend cooldown'}, ensure_ascii=False), flush=True)

# Test actual cooldown instead of changing the server clock or mutating rate-limit rows.
time.sleep(61)
for number, identity in ((phone, new), (bind_phone, old)):
    fresh = ok(call('/wx/phone/send', {'phone': number, 'consent': True}))
    profile = ok(call('/wx/phone/login', {'phone': number, 'challengeId': fresh['challengeId'], 'code': fresh['demoCode'], 'consent': True}))
    assert profile['id'] == identity['id'] and profile['nickname'] == identity['nickname']
    ok(call('/member/group-orders?scope=mine', token=profile['token']))
checks.append('registered phone login and bound historical account login reuse original identities')
print(json.dumps({'passed': len(checks), 'checks': checks}, ensure_ascii=False), flush=True)
