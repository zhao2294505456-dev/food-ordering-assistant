import fs from 'node:fs';
import path from 'node:path';
import crypto from 'node:crypto';

const names = ['chi_sim.traineddata', 'eng.traineddata'];
function valid(models) {
  return models && Object.keys(models).length === names.length && names.every(name => /^[a-f0-9]{64}$/.test(models[name] || ''));
}
export function bindOcrCache({ source, root, image, version, release }) {
  if (!/^ccr\.ccs\.tencentyun\.com\/[a-z0-9_-]+\/[a-z0-9_-]+:[A-Za-z0-9_.-]+$/.test(image || '')) throw new Error('Unexpected OCR cache image; deployment was not submitted.');
  const expected = JSON.parse(fs.readFileSync(path.join(source, 'ocr-models.json'), 'utf8'));
  const bootstrap = JSON.parse(fs.readFileSync(path.join(root, 'deploy/cloudbase/ocr-cache.json'), 'utf8'));
  if (!valid(expected)) throw new Error('OCR resource manifest is invalid.');
  let previous = release?.tessdata;
  if (!valid(previous)) {
    if (version !== bootstrap.bootstrapVersion) throw new Error('The current image has no verified OCR resource manifest.');
    previous = bootstrap.tessdata;
  }
  if (!valid(previous)) throw new Error('The OCR bootstrap manifest is invalid.');
  let included = 0;
  for (const name of names) {
    if (previous[name] === expected[name]) continue;
    const original = path.join(root, '后端/src/main/resources/tessdata', name);
    if (fs.lstatSync(original).isSymbolicLink()) throw new Error('OCR resources must not be symlinks.');
    if (crypto.createHash('sha256').update(fs.readFileSync(original)).digest('hex') !== expected[name]) throw new Error('Changed OCR resource does not match the checked-out source.');
    const destination = path.join(source, 'backend/src/main/resources/tessdata', name);
    fs.mkdirSync(path.dirname(destination), { recursive: true });
    fs.copyFileSync(original, destination);
    included++;
  }
  const dockerfile = path.join(source, 'Dockerfile'), text = fs.readFileSync(dockerfile, 'utf8');
  if (text.split('__OCR_CACHE_IMAGE__').length !== 2) throw new Error('The source-build Dockerfile has an invalid cache reference.');
  fs.writeFileSync(dockerfile, text.replace('__OCR_CACHE_IMAGE__', image));
  const marker = path.join(source, 'user/deployment.json'), metadata = JSON.parse(fs.readFileSync(marker, 'utf8'));
  fs.writeFileSync(marker, JSON.stringify({ ...metadata, tessdata: expected }));
  console.log(`OCR resources retained and checked by SHA-256; ${included} changed models added to the upload.`);
}
