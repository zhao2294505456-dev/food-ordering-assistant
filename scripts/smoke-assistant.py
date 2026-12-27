"""凑凑 AI 助手多账号实库联调自检脚本（Python 3 标准库）。
需在后端及本机 MySQL 启动后运行；仅写入明确标注的测试账号与测试拼单，不进行实际交易。
"""
import argparse
import json
import secrets
import time
import urllib.error
import urllib.request

parser = argparse.ArgumentParser()
parser.add_argument('--base-url', default='http://127.0.0.1:1000')
args = parser.parse_args()
base = args.base_url.rstrip('/')
checks = []


def call(path, method='GET', body=None, token=None, expected='200'):
    headers = {'Content-Type': 'application/json'}
    if token:
        headers['token'] = token
    req = urllib.request.Request(
        base + path,
        method=method,
        headers=headers,
        data=None if body is None else json.dumps(body).encode('utf-8'),
    )
    try:
        with urllib.request.urlopen(req, timeout=35) as response:
            result = json.load(response)
    except urllib.error.HTTPError as error:
        raise RuntimeError(f'HTTP请求失败：{method} {path} {error.code}') from error
    assert result['code'] == expected, (path, result.get('code'), result.get('msg'))
    return result.get('data')


stamp = str(time.time_ns())[-10:]
password = secrets.token_urlsafe(18)
users = [
    call('/wx/register', 'POST', {
        'account': f'ai_{role}_{stamp}',
        'password': password,
        'nickname': f'助手联调{role}',
    })
    for role in ['A', 'B', 'C', 'D']
]
a, b, c, d = [u['token'] for u in users]
shop = f'东门测试饭店_{stamp}'
pickup = f'杏苑1栋楼下_{stamp}'

# 1. A/B/C 各自发布同店同取餐点拼单；验证公开金额权限、版本冲突与边界校验
g_a = call('/member/group-orders', 'POST', {'shopName': shop, 'demand': '测试单A（公开15元）', 'pickupPoint': pickup}, a)['order']['id']
g_b = call('/member/group-orders', 'POST', {'shopName': shop, 'demand': '测试单B（公开8元）', 'pickupPoint': pickup}, b)['order']['id']
g_c = call('/member/group-orders', 'POST', {'shopName': shop, 'demand': '测试单C（未公开金额）', 'pickupPoint': pickup}, c)['order']['id']

# 非成员与非发起人不能读写公开金额
call(f'/member/group-orders/{g_a}/assistant-offer', 'GET', token=d, expected='422')
call(f'/member/group-orders/{g_a}/assistant-offer', 'PUT', {'amount': 15, 'enabled': True, 'version': 0}, token=d, expected='422')
# 金额边界校验
call(f'/member/group-orders/{g_a}/assistant-offer', 'PUT', {'amount': 0, 'enabled': True, 'version': 0}, token=a, expected='422')
call(f'/member/group-orders/{g_a}/assistant-offer', 'PUT', {'amount': 10000, 'enabled': True, 'version': 0}, token=a, expected='422')

offer_a = call(f'/member/group-orders/{g_a}/assistant-offer', 'PUT', {'amount': 15, 'enabled': True, 'version': 0}, token=a)
assert offer_a['availableCents'] == 1500 and offer_a['enabled'] is True and offer_a['version'] == 1
# 版本冲突拒绝覆盖
call(f'/member/group-orders/{g_a}/assistant-offer', 'PUT', {'amount': 20, 'enabled': True, 'version': 0}, token=a, expected='422')
offer_b = call(f'/member/group-orders/{g_b}/assistant-offer', 'PUT', {'amount': 8, 'enabled': True, 'version': 0}, token=b)
assert offer_b['availableCents'] == 800
checks.append('公开参考金额权限、金额边界、版本校验')

# 2. D 查询推荐：最多两条，优先覆盖12元缺口的 A(15元)，其次 B(8元)，未公开 C 排在后面
reply = call('/member/group-orders/assistant/chat', 'POST', {
    'message': '帮我找拼单搭子，还差12元',
    'shopName': shop,
    'pickupPoint': pickup,
    'gapCents': 1200,
    'history': [],
}, token=d)
assert reply['mode'] in ('DEEPSEEK', 'BASIC')
ids = [item['id'] for item in reply['candidates']]
assert len(ids) == 2 and ids == [g_a, g_b], ids
checks.append(f"推荐排序与上限2条（当前模式：{reply['mode']}）")

# 3. 非成员传入 groupId 被拒绝；D 加入 g_a 后，再次推荐排除已加入的 g_a，露出 g_c（未知金额为 null）
call('/member/group-orders/assistant/chat', 'POST', {
    'message': '下一步怎么做',
    'groupId': g_a,
    'shopName': '',
    'pickupPoint': '',
    'gapCents': None,
    'history': [],
}, token=d, expected='422')

call(f'/member/group-orders/{g_a}/join', 'POST', {}, token=d)
reply2 = call('/member/group-orders/assistant/chat', 'POST', {
    'message': '再帮我找找其他搭子',
    'shopName': shop,
    'pickupPoint': pickup,
    'gapCents': 1200,
    'history': [],
}, token=d)
ids2 = [item['id'] for item in reply2['candidates']]
assert g_a not in ids2 and ids2 == [g_b, g_c], ids2
assert reply2['candidates'][1]['availableCents'] is None
checks.append('非成员groupId拦截、排除已参与帖子、未公开金额返回null')

# 4. A 锁单后不能新公开金额，但仍可撤回；撤回后 B 也撤回公开金额，D 查询时金额为 null
call(f'/member/group-orders/{g_a}/ready', 'POST', {}, token=a)
call(f'/member/group-orders/{g_a}/assistant-offer', 'PUT', {'amount': 18, 'enabled': True, 'version': 1}, token=a, expected='422')
withdrawn_a = call(f'/member/group-orders/{g_a}/assistant-offer', 'PUT', {'amount': None, 'enabled': False, 'version': 1}, token=a)
assert withdrawn_a['enabled'] is False and withdrawn_a['availableCents'] is None
withdrawn_b = call(f'/member/group-orders/{g_b}/assistant-offer', 'PUT', {'amount': None, 'enabled': False, 'version': 1}, token=b)
assert withdrawn_b['enabled'] is False
reply3 = call('/member/group-orders/assistant/chat', 'POST', {
    'message': '帮我找搭子',
    'shopName': shop,
    'pickupPoint': pickup,
    'gapCents': 1200,
    'history': [],
}, token=d)
assert all(item['availableCents'] is None for item in reply3['candidates'])
checks.append('锁单后禁止公开但允许撤回、撤回后不再用于推荐')

print(json.dumps({
    'passed': len(checks),
    'mode': reply['mode'],
    'checks': checks,
    'notice': '仅创建测试记录，无实际交易；测试密码与token不输出',
}, ensure_ascii=False, indent=2))
