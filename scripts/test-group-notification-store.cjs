/* Real Vue/Pinia store with controlled network completions and timers. No browser or business data. */
const assert = require('node:assert/strict')
const fs = require('node:fs')
const path = require('node:path')
const vm = require('node:vm')
const { createRequire } = require('node:module')
const frontend = createRequire(path.resolve(__dirname, '../用户端/package.json'))
const ts = frontend('typescript')
const pinia = frontend('pinia')
const vue = frontend('vue')
const flush = () => new Promise(setImmediate)
function harness() {
  pinia.setActivePinia(pinia.createPinia())
  const pending = { summary: [], list: [], read: [], all: [] }
  const request = (kind, arg) => new Promise((resolve, reject) => pending[kind].push({ arg, resolve, reject }))
  const services = {
    getNotificationSummary: () => request('summary'), getNotifications: (cursor) => request('list', cursor),
    readNotification: (id) => request('read', id), readAllNotifications: (id) => request('all', id),
  }
  const timers = new Map(); let serial = 0
  const module = { exports: {} }
  const source = fs.readFileSync(path.resolve(__dirname, '../用户端/src/stores/modules/group-notifications.ts'), 'utf8')
  const code = ts.transpileModule(source, { compilerOptions: { module: ts.ModuleKind.CommonJS, target: ts.ScriptTarget.ES2020 } }).outputText
  vm.runInNewContext(code, { module, exports: module.exports, console, document: { hidden: false }, Date,
    require: (id) => id === 'vue' ? vue : id === 'pinia' ? pinia : services,
    setTimeout: (fn, delay) => { timers.set(++serial, { fn, delay }); return serial },
    clearTimeout: (id) => timers.delete(id),
  })
  return { store: module.exports.useGroupNotifications(), pending, timers,
    run(delay) { const pair = [...timers].find(([, timer]) => timer.delay === delay); assert.ok(pair, `Missing timer ${delay}`); timers.delete(pair[0]); pair[1].fn() },
  }
}
const item = (id, readAt = null) => ({ id, groupId: 'test', type: 'MEMBER_JOINED', shopName: '测试店', message: '有搭子加入', target: 'DETAIL', billVersion: null, createdAt: '2026-12-22T12:00:00', readAt })
const summary = (id, count) => ({ data: { latestId: id, unreadCount: count, latest: id ? item(id) : null } })
async function singletonAndSessionIsolation() {
  const h = harness(); const s = h.store
  s.session('account-a'); s.resume(); s.resume()
  assert.equal(h.pending.summary.length, 1, 'Multiple launchers must share one poll')
  h.pending.summary.shift().resolve(summary(3, 2)); await flush()
  assert.equal(s.bubble, null, 'First load never replays backlog')
  assert.equal([...h.timers.values()].filter((timer) => timer.delay === 10000).length, 1)
  s.refresh(); h.pending.summary.shift().resolve(summary(5, 4)); await flush()
  assert.match(s.bubble.message, /多条/)
  s.dismissBubble(); assert.equal(s.summary.unreadCount, 4, 'Dismissing bubble never reads messages')
  s.pause(); assert.equal(h.timers.size, 0, 'Hidden app stops polling')
  s.resume(); const old = h.pending.summary.shift()
  s.session('account-b'); const current = h.pending.summary.shift()
  old.resolve(summary(999, 999)); current.resolve(summary(1, 1)); await flush()
  assert.equal(s.summary.latestId, 1, 'Late response from previous account is ignored')
  assert.equal(s.bubble, null, 'Logging in does not replay backlog')
  s.session(''); assert.equal(s.summary.unreadCount, 0); assert.equal(h.timers.size, 0)
}
async function readAllSnapshotAndStaleSummary() {
  const h = harness(); const s = h.store
  s.session('account-a'); s.resume(); h.pending.summary.shift().resolve(summary(20, 2)); await flush()
  const loading = s.load()
  h.pending.list.shift().resolve({ data: { items: [item(20), item(19)], latestId: 20, unreadCount: 2, nextCursor: null } })
  await loading; const stale = h.pending.summary.shift()
  const reading = s.markAll()
  assert.equal(h.pending.all[0].arg, 20, 'Read-all sends the displayed upper bound')
  h.pending.all.shift().resolve({ data: null }); await reading
  stale.resolve(summary(21, 3)); await flush()
  assert.equal(s.summary.latestId, 20, 'Pre-read in-flight summary cannot overwrite acknowledged read state')
  h.run(0); h.pending.summary.shift().resolve(summary(21, 1)); await flush()
  assert.equal(s.summary.unreadCount, 1, 'New arrival above the upper bound remains unread')
  assert.ok(s.items.every((entry) => entry.readAt))
  s.pause()
}
async function oldAccountCannotPopulateList() {
  const h = harness(); const s = h.store
  s.session('a'); s.resume(); h.pending.summary.shift().resolve(summary(1, 1)); await flush()
  const loading = s.load(); const old = h.pending.list.shift()
  s.session('b'); old.resolve({ data: { items: [item(500)], latestId: 500, nextCursor: null } })
  await loading
  assert.equal(s.items.length, 0, 'Old-account history must never populate new session')
  s.session('')
}
;(async () => {
  await singletonAndSessionIsolation(); await readAllSnapshotAndStaleSummary(); await oldAccountCannotPopulateList()
  console.log('PASS 3 notification-store regressions: singleton/visibility, session isolation, read-all race')
})().catch((error) => { console.error(error); process.exitCode = 1 })
