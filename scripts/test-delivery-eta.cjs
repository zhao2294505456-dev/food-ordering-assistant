const fs = require('node:fs')
const path = require('node:path')
const assert = require('node:assert/strict')
const { createRequire } = require('node:module')
const root = path.resolve(__dirname, '..')
const userRequire = createRequire(path.join(root, '用户端/package.json'))
const ts = userRequire('typescript')
const code = ts.transpileModule(fs.readFileSync(path.join(root, '用户端/src/utils/delivery-eta.ts'), 'utf8'), { compilerOptions: { module: ts.ModuleKind.CommonJS } }).outputText
const compiled = { exports: {} }
new Function('exports', 'module', code)(compiled.exports, compiled)
const { etaCountdown, etaTimestamp } = compiled.exports
const start = '2026-12-21T12:35:00', end = '2026-12-21T12:45:00'
assert.equal(etaTimestamp(start), Date.parse('2026-12-21T04:35:00Z'))
assert.equal(etaCountdown(start, end, etaTimestamp('2026-12-21T12:17:00'), false).text, '距预计时段开始还有 18 分钟')
assert.equal(etaCountdown(start, end, etaTimestamp('2026-12-21T12:31:00'), false).near, true)
assert.equal(etaCountdown(start, end, etaTimestamp('2026-12-21T12:40:00'), false).near, true)
assert.equal(etaCountdown(start, end, etaTimestamp('2026-12-21T12:46:00'), false).overdue, true)
assert.equal(etaCountdown(start, end, etaTimestamp('2026-12-21T12:46:00'), true).near, false)
assert.match(etaCountdown(start, end, etaTimestamp('2026-12-21T12:46:00'), false).text, /不代表已送达或已延误/)
assert.equal(etaCountdown(null, null, Date.now(), false).near, false)
assert.equal(etaCountdown('2026-12-21T23:55:00', '2026-12-22T00:10:00', etaTimestamp('2026-12-22T00:05:00'), false).near, true)
console.log('PASS: Beijing timezone, countdown, near-arrival, expired, closed and midnight behavior')
