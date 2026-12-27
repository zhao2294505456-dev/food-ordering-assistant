import fs from 'node:fs';
import path from 'node:path';
import { spawn, execFileSync } from 'node:child_process';

const root = path.resolve(import.meta.dirname, '../..');
const url = process.env.CAMPUS_POSTGRES_TEST_URL || '';
if (!/^jdbc:postgresql:\/\/127\.0\.0\.1:\d+\/campus_pg_test_[A-Za-z0-9_]+$/.test(url)) throw new Error('Packaged Jar smoke tests require an isolated local PostgreSQL test database.');
const jar = path.join(root, '后端/target/template.jar');
if (!fs.existsSync(jar)) throw new Error('Build the backend Jar before the smoke test.');
const jarTool = process.env.JAVA_HOME ? path.join(process.env.JAVA_HOME, 'bin', process.platform === 'win32' ? 'jar.exe' : 'jar') : 'jar';
const entries = execFileSync(jarTool, ['tf', jar], { encoding: 'utf8', windowsHide: true }).split(/\r?\n/);
if (entries.some(name => /^BOOT-INF\/lib\/jjwt-\d/.test(name))) throw new Error('The packaged Jar contains a conflicting legacy JWT aggregate library.');
const jwt = entries.map(name => name.match(/^BOOT-INF\/lib\/jjwt-(api|impl|jackson)-(.+)\.jar$/)).filter(Boolean);
if (jwt.length !== 3 || new Set(jwt.map(match => match[2])).size !== 1) throw new Error('The packaged JWT components do not have one consistent version.');
const env = {
  ...process.env,
  SPRING_PROFILES_ACTIVE: 'postgres,cloudbase',
  SPRING_DATASOURCE_URL: url,
  SPRING_DATASOURCE_USERNAME: process.env.CAMPUS_POSTGRES_TEST_USER || 'campus_test',
  SPRING_DATASOURCE_PASSWORD: process.env.CAMPUS_POSTGRES_TEST_PASSWORD || '',
  CAMPUS_JWT_SECRET: 'ci-only-packaged-jar-smoke-test-never-use-in-production',
  CAMPUS_BOOTSTRAP_ADMIN: '',
  CAMPUS_BOOTSTRAP_PASSWORD: '',
  CAMPUS_SMS_PROVIDER: 'none',
  CAMPUS_SMS_ENABLED: 'false',
};
const child = spawn(process.env.CAMPUS_SMOKE_JAVA || 'java', ['-jar', jar, '--server.address=127.0.0.1', '--server.port=18081'], { cwd: root, env, windowsHide: true, stdio: ['ignore', 'pipe', 'pipe'] });
let output = '', exited = false;
const collect = data => { output = (output + data.toString()).slice(-128000); };
child.stdout.on('data', collect); child.stderr.on('data', collect);
child.on('error', () => { exited = true; });
child.on('exit', () => { exited = true; });
try {
  const deadline = Date.now() + 80000;
  let ready = false;
  while (Date.now() < deadline && !exited) {
    try {
      const response = await fetch('http://127.0.0.1:18081/healthz', { signal: AbortSignal.timeout(1500) });
      if (response.ok && (await response.json()).status === 'UP') { ready = true; break; }
    } catch { /* The packaged application has not bound its test port yet. */ }
    await new Promise(resolve => setTimeout(resolve, 500));
  }
  if (!ready) {
    for (const [name, value] of Object.entries(env)) if (/PASSWORD|SECRET|KEY|TOKEN/.test(name) && value?.length >= 8) output = output.split(value).join('[REDACTED]');
    console.error(output.slice(-14000));
    throw new Error('The packaged Jar did not become ready against the isolated test database.');
  }
  console.log('Packaged Jar booted successfully; application and PostgreSQL health are UP.');
} finally {
  if (!exited) {
    child.kill();
    await Promise.race([new Promise(resolve => child.once('close', resolve)), new Promise(resolve => setTimeout(resolve, 5000))]);
  }
  if (!exited) { child.kill('SIGKILL'); child.stdout.destroy(); child.stderr.destroy(); child.unref(); }
}
