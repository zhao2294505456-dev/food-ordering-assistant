import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import crypto from 'node:crypto';
import { bindOcrCache } from './ocr-cache.mjs';

const baseline = { 'chi_sim.traineddata': 'a'.repeat(64), 'eng.traineddata': 'b'.repeat(64) };
const image = 'ccr.ccs.tencentyun.com/test/cou-campus:verified';
function fixture(t, expected = baseline) {
  const root = fs.mkdtempSync(path.join(os.tmpdir(), 'campus-ocr-test-'));
  t.after(() => { if (!path.resolve(root).startsWith(path.resolve(os.tmpdir()) + path.sep)) throw new Error('Unexpected cleanup target'); fs.rmSync(root, { recursive: true, force: true }); });
  const source = path.join(root, 'context');
  for (const directory of ['context/user', 'deploy/cloudbase', '后端/src/main/resources/tessdata']) fs.mkdirSync(path.join(root, directory), { recursive: true });
  fs.writeFileSync(path.join(source, 'Dockerfile'), 'FROM __OCR_CACHE_IMAGE__ AS ocr-cache\n');
  fs.writeFileSync(path.join(source, 'ocr-models.json'), JSON.stringify(expected));
  fs.writeFileSync(path.join(source, 'user/deployment.json'), JSON.stringify({ commit: 'c'.repeat(40) }));
  fs.writeFileSync(path.join(root, 'deploy/cloudbase/ocr-cache.json'), JSON.stringify({ bootstrapVersion: 'cou-campus-005', bootstrapCommit: 'd'.repeat(40), tessdata: baseline }));
  return { root, source, image, version: 'cou-campus-005', release: null };
}
test('unchanged models stay in the Shanghai cache and their hashes enter the public release marker', t => {
  const context = fixture(t);
  bindOcrCache(context);
  assert.equal(fs.existsSync(path.join(context.source, 'backend')), false);
  assert.deepEqual(JSON.parse(fs.readFileSync(path.join(context.source, 'user/deployment.json'))).tessdata, baseline);
  assert.match(fs.readFileSync(path.join(context.source, 'Dockerfile'), 'utf8'), /ccr\.ccs\.tencentyun\.com/);
});
test('changed model bytes are included and verified against the checkout', t => {
  const data = Buffer.from('new test OCR data'), hash = crypto.createHash('sha256').update(data).digest('hex');
  const context = fixture(t, { ...baseline, 'chi_sim.traineddata': hash });
  fs.writeFileSync(path.join(context.root, '后端/src/main/resources/tessdata/chi_sim.traineddata'), data);
  bindOcrCache(context);
  assert.deepEqual(fs.readFileSync(path.join(context.source, 'backend/src/main/resources/tessdata/chi_sim.traineddata')), data);
  assert.equal(fs.existsSync(path.join(context.source, 'backend/src/main/resources/tessdata/eng.traineddata')), false);
});
test('different model bytes cannot replace a verified OCR resource', t => {
  const context = fixture(t, { ...baseline, 'chi_sim.traineddata': 'c'.repeat(64) });
  fs.writeFileSync(path.join(context.root, '后端/src/main/resources/tessdata/chi_sim.traineddata'), 'wrong data');
  assert.throws(() => bindOcrCache(context), /does not match/);
});
test('cache image cannot inject Dockerfile instructions', t => {
  const context = fixture(t);
  assert.throws(() => bindOcrCache({ ...context, image: image + '\nRUN invalid' }), /Unexpected OCR cache image/);
});
test('model filenames cannot escape the source directory', t => {
  const context = fixture(t, { '../../private.txt': 'a'.repeat(64), 'eng.traineddata': 'b'.repeat(64) });
  assert.throws(() => bindOcrCache(context), /manifest is invalid/);
});
test('unknown images without model metadata cannot silently reuse unverified language files', t => {
  const context = fixture(t);
  assert.throws(() => bindOcrCache({ ...context, version: 'cou-campus-999' }), /no verified OCR resource manifest/);
});
