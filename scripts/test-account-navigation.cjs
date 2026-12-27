const assert = require('node:assert/strict');
const fs = require('node:fs');
const vm = require('node:vm');
const path = require('node:path');
const ts = require('../用户端/node_modules/typescript');
const test = require('node:test');

function moduleAt(file, dependencies = {}, globals = {}) {
  const source = fs.readFileSync(path.resolve(__dirname, '..', file), 'utf8');
  const code = ts.transpileModule(source, { compilerOptions: { module: ts.ModuleKind.CommonJS, target: ts.ScriptTarget.ES2022 } }).outputText;
  const exports = {};
  const vue = { ref: value => ({ value }), computed: read => ({ get value() { return read(); } }) };
  vm.runInNewContext(code, { exports, require: name => {
    if (name === 'vue') return vue;
    if (name === 'pinia') return { defineStore: (_id, setup) => setup };
    if (name in dependencies) return dependencies[name];
    throw new Error('Unexpected dependency ' + name);
  }, ...globals });
  return exports;
}
const labels = moduleAt('用户端/src/utils/identity-status.ts');
const deferred = () => { let resolve, reject; const promise = new Promise((a, b) => { resolve = a; reject = b; }); return { promise, resolve, reject }; };
const flush = () => new Promise(resolve => setImmediate(resolve));

test('review reminders reflect real states; unknown is never pending submission', () => {
  assert.equal(labels.identityNeedsAttention(null), false);
  assert.equal(labels.identityStatusLabel(null), '状态暂不可用');
  for (const [status, attention, label] of [
    ['NONE', true, '待提交'], ['PENDING', false, '审核中'],
    ['APPROVED', false, '材料审核通过'], ['REJECTED', true, '未通过，待修改'],
  ]) {
    assert.equal(labels.identityNeedsAttention(status), attention);
    assert.equal(labels.identityStatusLabel(status), label);
  }
});
function identity(get) {
  return moduleAt('用户端/src/stores/modules/identity-status.ts', {
    '@/services/identity': { getIdentitySummary: get }, '@/utils/identity-status': labels,
  }).useIdentityStatus();
}
test('failed review reads clear stale reminders instead of fabricating NONE', async () => {
  const store = identity(async () => { throw new Error('offline'); });
  store.session('local-session-A'); store.accept('NONE');
  await store.refresh();
  assert.equal(store.status.value, null);
  assert.equal(store.attention.value, false);
  assert.equal(store.failed.value, true);
});
test('late identity response cannot cross account boundaries', async () => {
  const request = deferred(); const store = identity(() => request.promise);
  store.session('local-session-A'); const pending = store.refresh();
  store.session('local-session-B'); request.resolve({ data: { status: 'APPROVED' } }); await pending;
  assert.equal(store.status.value, null);
  assert.equal(store.loading.value, false);
});
test('fresh identity page state supersedes a stale settings read', async () => {
  const request = deferred(); const store = identity(() => request.promise);
  store.session('local-session-A'); const pending = store.refresh();
  store.accept('PENDING'); request.resolve({ data: { status: 'NONE' } }); await pending;
  assert.equal(store.status.value, 'PENDING');
  assert.equal(store.attention.value, false);
});
function unread(get) {
  const badges = [];
  const store = moduleAt('用户端/src/stores/modules/message-unread.ts', {
    '@/services/message': { getUnreadCount: get },
  }, { uni: { setTabBarBadge: value => badges.push({ ...value, fail: undefined }), removeTabBarBadge: value => badges.push({ index: value.index, text: null }) },
    setInterval: () => 1, clearInterval: () => {},
  }).useMessageUnread();
  return { store, badges };
}
test('message badge uses server count and clears after a real zero', async () => {
  let count = 120; const { store, badges } = unread(async () => ({ data: count }));
  store.session('local-session-A'); await flush();
  assert.equal(badges.at(-1).index, 2); assert.equal(badges.at(-1).text, '99+');
  count = 0; await store.refresh();
  assert.equal(store.count.value, 0); assert.equal(badges.at(-1).text, null);
});
test('late unread requests cannot restore the previous account badge', async () => {
  const request = deferred(); const { store, badges } = unread(() => request.promise);
  store.session('local-session-A'); store.session('');
  request.resolve({ data: 9 }); await flush();
  assert.equal(store.count.value, null); assert.equal(badges.at(-1).text, null);
});
test('out of order unread responses cannot undo a newer read', async () => {
  const first = deferred(); let calls = 0;
  const { store } = unread(() => ++calls === 1 ? first.promise : Promise.resolve({ data: 0 }));
  store.session('local-session-A'); await store.refresh(); first.resolve({ data: 3 }); await flush();
  assert.equal(store.count.value, 0);
});
test('invalid unread payloads never become a badge', async () => {
  const { store, badges } = unread(async () => ({ data: -2 }));
  store.session('local-session-A'); await flush();
  assert.equal(store.count.value, null); assert.equal(badges.at(-1).text, null);
});

const { createPublishIntent } = moduleAt('用户端/src/utils/publish-intent.ts');
test('central publish action opens the existing composer only once after tab navigation', () => {
  const intent = createPublishIntent();
  intent.request('local-session-A', 1000);
  assert.equal(intent.take('local-session-A', 1200), true);
  assert.equal(intent.take('local-session-A', 1300), false);
});
test('publish navigation cannot carry a previous account action into another session', () => {
  const intent = createPublishIntent();
  intent.request('local-session-A', 1000);
  assert.equal(intent.take('local-session-B', 1200), false);
  intent.request('', 1300);
  assert.equal(intent.take('', 1400), false);
});
test('cancelled or expired navigation never unexpectedly reopens a publishing form', () => {
  const intent = createPublishIntent();
  intent.request('local-session-A', 1000); intent.cancel();
  assert.equal(intent.take('local-session-A', 1200), false);
  intent.request('local-session-A', 2000);
  assert.equal(intent.take('local-session-A', 12001), false);
});
