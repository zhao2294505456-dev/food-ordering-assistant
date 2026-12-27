import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import crypto from 'node:crypto';
import { bindFrontendCache } from './frontend-cache.mjs';

function fixture(t) {
  const root = fs.mkdtempSync(path.join(os.tmpdir(), 'campus-assets-test-'));
  t.after(() => { if (!path.resolve(root).startsWith(path.resolve(os.tmpdir()) + path.sep)) throw new Error('Unexpected cleanup target'); fs.rmSync(root, { recursive: true, force: true }); });
  const source = path.join(root, 'context');
  for (const directory of ['context/user', 'context/console/assets', 'deploy/cloudbase']) fs.mkdirSync(path.join(root, directory), { recursive: true });
  const filename = path.join(source, 'console/assets/hero.png'), data = Buffer.alloc(512 * 1024 + 1, 17);
  const hash = crypto.createHash('sha256').update(data).digest('hex');
  fs.writeFileSync(filename, data);
  fs.writeFileSync(path.join(source, 'Dockerfile'), 'WORKDIR /opt/campus\n# __CACHED_FRONTEND_ASSETS__\n');
  fs.writeFileSync(path.join(source, 'user/deployment.json'), JSON.stringify({ commit: 'a'.repeat(40), tessdata: { preserved: true } }));
  fs.writeFileSync(path.join(root, 'deploy/cloudbase/ocr-cache.json'), JSON.stringify({ bootstrapVersion: 'cou-campus-005' }));
  fs.writeFileSync(path.join(root, 'deploy/cloudbase/frontend-cache.json'), JSON.stringify({ 'console/assets/hero.png': hash }));
  return { root, source, version: 'cou-campus-005', release: null, filename, hash };
}
test('unchanged large assets retain their bytes through a verified copy and checksum', t => {
  const context = fixture(t);
  bindFrontendCache(context);
  assert.equal(fs.existsSync(context.filename), false);
  assert.match(fs.readFileSync(path.join(context.source, 'Dockerfile'), 'utf8'), /COPY --from=ocr-cache/);
  assert.equal(fs.readFileSync(path.join(context.source, 'frontend-cache.sha256'), 'utf8'), `${context.hash}  console/assets/hero.png\n`);
  const release = JSON.parse(fs.readFileSync(path.join(context.source, 'user/deployment.json')));
  assert.deepEqual(release.tessdata, { preserved: true });
  assert.equal(release.staticAssets['console/assets/hero.png'], context.hash);
});
test('changed assets are uploaded instead of replaced by an older image', t => {
  const context = fixture(t);
  bindFrontendCache({ ...context, version: 'cou-campus-008', release: { staticAssets: { 'console/assets/hero.png': 'b'.repeat(64) } } });
  assert.equal(fs.existsSync(context.filename), true);
  assert.equal(fs.readFileSync(path.join(context.source, 'frontend-cache.sha256'), 'utf8'), '');
});
test('unknown cache metadata cannot silently remove a current asset', t => {
  const context = fixture(t);
  bindFrontendCache({ ...context, version: 'cou-campus-999' });
  assert.equal(fs.existsSync(context.filename), true);
});
test('cache metadata cannot inject Dockerfile instructions or escape the public site directory', t => {
  const context = fixture(t);
  bindFrontendCache({ ...context, version: 'cou-campus-008', release: { staticAssets: { 'console/assets/hero.png"]\nRUN invalid': context.hash, '../../private.txt': context.hash } } });
  assert.equal(fs.existsSync(context.filename), true);
  assert.doesNotMatch(fs.readFileSync(path.join(context.source, 'Dockerfile'), 'utf8'), /RUN invalid|private\.txt/);
});
