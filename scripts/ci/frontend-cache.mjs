import fs from 'node:fs';
import path from 'node:path';
import crypto from 'node:crypto';

function safePath(value) {
  return /^(user|console)\/[A-Za-z0-9_./-]+$/.test(value) && value.split('/').every(part => part && part !== '.' && part !== '..');
}
export function bindFrontendCache({ source, root, version, release }) {
  const bootstrap = JSON.parse(fs.readFileSync(path.join(root, 'deploy/cloudbase/ocr-cache.json'), 'utf8'));
  const previous = release?.staticAssets || (version === bootstrap.bootstrapVersion ? JSON.parse(fs.readFileSync(path.join(root, 'deploy/cloudbase/frontend-cache.json'), 'utf8')) : {});
  const expected = {}, cached = [];
  function walk(directory, relative) {
    for (const entry of fs.readdirSync(directory, { withFileTypes: true })) {
      const filename = path.join(directory, entry.name), name = relative + '/' + entry.name;
      if (entry.isSymbolicLink()) throw new Error('Frontend artifacts must not contain symlinks.');
      if (entry.isDirectory()) walk(filename, name);
      else if (fs.statSync(filename).size >= 512 * 1024 && safePath(name)) {
        const hash = crypto.createHash('sha256').update(fs.readFileSync(filename)).digest('hex');
        expected[name] = hash;
        if (previous[name] === hash) cached.push({ name, filename, hash });
      }
    }
  }
  for (const name of ['user', 'console']) walk(path.join(source, name), name);
  const dockerfile = path.join(source, 'Dockerfile'), text = fs.readFileSync(dockerfile, 'utf8');
  if (text.split('# __CACHED_FRONTEND_ASSETS__').length !== 2) throw new Error('Invalid frontend cache marker in the source Dockerfile.');
  const copies = cached.map(asset => `COPY --from=ocr-cache ${JSON.stringify(['/opt/site/' + asset.name, '/opt/site/' + asset.name])}`).join('\n');
  fs.writeFileSync(dockerfile, text.replace('# __CACHED_FRONTEND_ASSETS__', copies));
  fs.writeFileSync(path.join(source, 'frontend-cache.sha256'), cached.map(asset => `${asset.hash}  ${asset.name}\n`).join(''));
  const marker = path.join(source, 'user/deployment.json'), metadata = JSON.parse(fs.readFileSync(marker, 'utf8'));
  fs.writeFileSync(marker, JSON.stringify({ ...metadata, staticAssets: expected }));
  for (const asset of cached) fs.unlinkSync(asset.filename);
  console.log(`Reusing ${cached.length} unchanged public frontend assets from the verified Shanghai image.`);
}
