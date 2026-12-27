import fs from 'node:fs';
import path from 'node:path';
import { execFileSync } from 'node:child_process';
import crypto from 'node:crypto';

const root = path.resolve(import.meta.dirname, '../..');
const sha = process.env.GITHUB_SHA || execFileSync('git', ['rev-parse', 'HEAD'], { cwd: root, encoding: 'utf8' }).trim();
if (!/^[a-f0-9]{40}$/.test(sha)) throw new Error('Invalid release commit');
const output = path.join(root, '.runtime', `ci-upload-${sha}`);
if (fs.existsSync(output) && fs.readdirSync(output).length) throw new Error('Upload directory is not empty');
fs.mkdirSync(output, { recursive: true });
for (const [source, name] of [['用户端/dist/build/h5', 'user'], ['管理端/dist', 'console']]) {
  fs.cpSync(path.join(root, source), path.join(output, name), { recursive: true, errorOnExist: true });
}
const files = execFileSync('git', ['ls-files', '-z', '--', '后端/pom.xml', '后端/src/main'], { cwd: root, encoding: 'utf8' }).split('\0').filter(Boolean);
const models = {};
for (const file of files) {
  if (fs.lstatSync(path.join(root, file)).isSymbolicLink()) throw new Error('Backend source contains a symlink.');
  if (file.startsWith('后端/src/main/resources/tessdata/')) {
    const name = path.basename(file);
    if (!['chi_sim.traineddata', 'eng.traineddata'].includes(name)) throw new Error('Review new OCR resource names before deploying.');
    models[name] = crypto.createHash('sha256').update(fs.readFileSync(path.join(root, file))).digest('hex');
    continue;
  }
  const destination = path.join(output, 'backend', file.slice('后端/'.length));
  if (fs.lstatSync(path.join(root, file)).isSymbolicLink()) throw new Error('Backend source contains a symlink.');
  fs.mkdirSync(path.dirname(destination), { recursive: true });
  fs.copyFileSync(path.join(root, file), destination);
}
if (Object.keys(models).length !== 2) throw new Error('Required OCR resources are missing.');
fs.writeFileSync(path.join(output, 'ocr-models.json'), JSON.stringify(models));
fs.writeFileSync(path.join(output, 'frontend-cache.sha256'), '');
fs.writeFileSync(path.join(output, 'tessdata.sha256'), Object.entries(models).map(([name, hash]) => `${hash}  src/main/resources/tessdata/${name}\n`).join(''));
for (const [source, name] of [['Dockerfile.source', 'Dockerfile'], ['.dockerignore.source', '.dockerignore'], ['nginx.conf', 'nginx.conf'], ['entrypoint.sh', 'entrypoint.sh'], ['maven-settings.xml', 'backend/maven-settings.xml']]) {
  fs.writeFileSync(path.join(output, name), fs.readFileSync(path.join(root, 'deploy/cloudbase', source), 'utf8').replace(/\r\n/g, '\n'));
}
fs.writeFileSync(path.join(output, 'user/deployment.json'), JSON.stringify({ commit: sha, builtAt: new Date().toISOString() }));
const allowed = new Set(['backend', 'user', 'console', 'Dockerfile', '.dockerignore', 'nginx.conf', 'entrypoint.sh', 'ocr-models.json', 'tessdata.sha256', 'frontend-cache.sha256']);
for (const item of fs.readdirSync(output)) if (!allowed.has(item)) throw new Error('Unexpected upload item');
function check(directory) {
  for (const entry of fs.readdirSync(directory, { withFileTypes: true })) {
    if (entry.isSymbolicLink()) throw new Error('Symlinks are not permitted in the upload');
    if (/^(\.env(?:\..*)?|local\.ps1|mysql\.env|credentials\.json)$|\.(pem|key)$/i.test(entry.name)) throw new Error('Private configuration in upload');
    if (entry.isDirectory()) check(path.join(directory, entry.name));
  }
}
check(output);
if (process.env.GITHUB_OUTPUT) fs.appendFileSync(process.env.GITHUB_OUTPUT, `directory=${output}\n`);
console.log(`Prepared release ${sha}: tested backend source and compiled frontends; OCR resources will be verified against the current Shanghai image.`);
