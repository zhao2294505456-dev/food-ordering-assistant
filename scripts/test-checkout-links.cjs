// 使用与 Java 相同的案例验证真正的前端解析函数；不增加测试依赖。
const fs = require('node:fs')
const path = require('node:path')
const assert = require('node:assert/strict')
const { createRequire } = require('node:module')
const root = path.resolve(__dirname, '..')
const requireUser = createRequire(path.join(root, '用户端/package.json'))
const ts = requireUser('typescript')
const source = fs.readFileSync(path.join(root, '用户端/src/utils/checkout.ts'), 'utf8')
const code = ts.transpileModule(source, { compilerOptions: { module: ts.ModuleKind.CommonJS, target: ts.ScriptTarget.ES2020 } }).outputText
const compiled = { exports: {} }
new Function('exports', 'require', 'module', code)(compiled.exports, requireUser, compiled)
const cases = JSON.parse(fs.readFileSync(path.join(root, '后端/src/test/resources/checkout-links.json'), 'utf8'))
for (const row of cases) {
  const parse = () => row.platform === 'jd'
    ? compiled.exports.normalizeOrderShareLink(row.input)
    : compiled.exports.normalizeCheckoutLink(row.input, row.platform)
  if (row.error) assert.throws(parse, undefined, row.input)
  else assert.equal(parse(), row.expected, row.input)
}
assert.equal(compiled.exports.normalizeOrderShareLink('京东 http://3.cn/order-test'), 'https://3.cn/order-test')
console.log(`PASS: ${cases.length} frontend share-link cases and JD order progress link`)
