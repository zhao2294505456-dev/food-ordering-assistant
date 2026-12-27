import fs from 'node:fs';
import path from 'node:path';
import crypto from 'node:crypto';
import { spawn } from 'node:child_process';
import { bindOcrCache } from './ocr-cache.mjs';
import { bindFrontendCache } from './frontend-cache.mjs';

const root = path.resolve(import.meta.dirname, '../..');
const config = JSON.parse(fs.readFileSync(path.join(root, 'deploy/cloudbase/service.json'), 'utf8'));
const cwd = process.env.CLOUDBASE_CI_AUTH_CWD || root;
const cli = process.env.CLOUDBASE_CLI_JS ? process.execPath : 'tcb';
const prefix = process.env.CLOUDBASE_CLI_JS ? [process.env.CLOUDBASE_CLI_JS] : [];
const common = ['--env-id', config.envId, '--region', config.region, '--cwd', cwd];

// CLI output may contain server variables. Keep it in memory and never echo it or attach it to errors.
async function tcb(args, label) {
  return new Promise((resolve, reject) => {
    const child = spawn(cli, [...prefix, ...args], { cwd, env: { ...process.env, TCB_IS_INTL: 'false' }, windowsHide: true, stdio: ['ignore', 'pipe', 'pipe'] });
    let output = '', errors = '', size = 0;
    const timeout = setTimeout(() => {
      clearInterval(heartbeat);
      child.kill('SIGKILL'); child.stdout.destroy(); child.stderr.destroy(); child.unref();
      reject(new Error(`${label} timed out; inspect CloudBase console logs.`));
    }, 2 * 60 * 1000);
    const heartbeat = setInterval(() => console.log(`${label} is running.`), 30000);
    const collect = chunk => { size += chunk.length; if (size > 32 * 1024 * 1024) child.kill(); else output += chunk.toString(); };
    child.stdout.on('data', collect);
    child.stderr.on('data', chunk => { if (errors.length < 1024 * 1024) errors += chunk.toString(); });
    child.on('error', () => { clearTimeout(timeout); clearInterval(heartbeat); reject(new Error(`${label} could not start.`)); });
    child.on('close', code => {
      clearTimeout(timeout); clearInterval(heartbeat);
      if (code !== 0) {
        let safeCode = '';
        try { const problem = decode(output + errors).error?.code; if (/^[A-Za-z][A-Za-z0-9_.-]{0,79}$/.test(problem || '')) safeCode = ` (${problem})`; } catch {}
        reject(new Error(`${label} failed${safeCode}; inspect the protected CloudBase console logs.`));
      }
      else resolve(output);
    });
  });
}
function decode(text) {
  try { return JSON.parse(text.slice(text.indexOf('{'), text.lastIndexOf('}') + 1)); }
  catch { throw new Error('CloudBase returned an invalid JSON result; raw output was not printed.'); }
}
async function api(service, action, body) {
  const response = decode(await tcb(['api', service, action, '--api-version', service === 'tcb' ? '2018-06-08' : '2022-02-17', '--body', JSON.stringify(body), '--json', ...common], action));
  if (response.error) throw new Error(`${action} returned an error; raw output was not printed.`);
  return response.data?.Response || response.data || response.Response || response;
}
const target = { EnvId: config.envId, ServerName: config.serverName };
async function task(taskId = 0) {
  return (await api('tcbr', 'DescribeServerManageTask', { ...target, TaskId: taskId })).Task;
}
async function upload(source, info, probe = false) {
  if (!info.UploadUrl || !info.PackageName || !info.PackageVersion) throw new Error('CloudBase did not issue complete upload metadata.');
  await new Promise((resolve, reject) => {
    const child = spawn(process.env.CLOUDBASE_UPLOAD_PYTHON || 'python3', [path.join(root, probe ? 'scripts/ci/probe_cloudbase_upload.py' : 'scripts/ci/upload_cloudbase.py'), source], { cwd, windowsHide: true, stdio: ['pipe', 'inherit', 'ignore'] });
    const timeout = setTimeout(() => { child.kill(); reject(new Error('Upload exceeded its time limit; no deployment was submitted.')); }, (probe ? 2 : 12) * 60 * 1000);
    child.on('error', () => { clearTimeout(timeout); reject(new Error('The compiled uploader could not start.')); });
    child.on('close', code => { clearTimeout(timeout); if (code === 0) resolve(); else reject(new Error('Compiled upload failed; no deployment was submitted.')); });
    child.stdin.on('error', () => {});
    // Signed URL and headers travel only through stdin, never command arguments or logs.
    child.stdin.end(JSON.stringify({ UploadUrl: info.UploadUrl, UploadHeaders: info.UploadHeaders || [] }));
  });
}
async function publish(source) {
  const previous = await task();
  if (previous?.Status && !['finished', 'failed', 'stopped'].includes(previous.Status)) throw new Error('Another CloudBase service change is in progress; it was not cancelled.');
  if (fs.existsSync(path.join(source, 'ocr-models.json'))) {
    const records = await api('tcbr', 'DescribeCloudRunDeployRecord', target);
    const active = (records.DeployRecords || []).filter(record => record.Status === 'normal' && record.FlowRatio === 100 && record.HasTraffic === true);
    if (active.length !== 1) throw new Error('A single stable Shanghai image is required for OCR resource reuse.');
    let release = null;
    try {
      const response = await fetch(config.publicUrl + '/deployment.json', { redirect: 'error', headers: { 'cache-control': 'no-cache' }, signal: AbortSignal.timeout(30000) });
      if (response.ok) release = await response.json();
    } catch { /* Only the explicitly verified bootstrap version may omit the model manifest. */ }
    const cache = { source, root, image: active[0].ImageUrl, version: `${config.serverName}-${active[0].DeployId}`, release };
    bindOcrCache(cache);
    bindFrontendCache(cache);
  }
  // Public contracts: https://cloud.tencent.com/document/api/876/48345 and /api/1243/75709.
  // Separate upload from deployment because the CLI's combined uploader stalled before creating a task.
  const info = await api('tcb', 'DescribeCloudBaseBuildService', { EnvId: config.envId, ServiceName: config.serverName });
  await upload(source, info);
  const result = await api('tcbr', 'UpdateCloudRunServer', {
    ...target,
    DeployInfo: { DeployType: 'package', PackageName: info.PackageName, PackageVersion: info.PackageVersion, ReleaseType: 'FULL' },
    // Omit EnvParam entirely, preserving all online secrets and configuration.
    Items: [{ Key: 'HasDockerfile', BoolValue: true }, { Key: 'Port', IntValue: config.port }, { Key: 'InitialDelaySeconds', IntValue: config.initialDelaySeconds }, { Key: 'MinNum', IntValue: config.minInstances }, { Key: 'MaxNum', IntValue: config.maxInstances }, { Key: 'AccessTypes', ArrayValue: ['PUBLIC'] }],
  });
  let taskId = result.TaskId || 0, lastStatus = '';
  const deadline = Date.now() + 15 * 60 * 1000;
  while (Date.now() < deadline) {
    const current = await task(taskId);
    if (current?.Id && current.Id !== previous?.Id) {
      taskId = current.Id;
      if (current.Status !== lastStatus) { console.log(`CloudBase release status: ${current.Status}.`); lastStatus = current.Status; }
      if (current.Status === 'finished') return;
      if (['failed', 'stopped'].includes(current.Status)) throw new Error('CloudBase release did not finish; inspect the protected build/runtime logs.');
    }
    await new Promise(resolve => setTimeout(resolve, 10000));
  }
  throw new Error('CloudBase release timed out; check the current task before starting another release.');
}
async function detail() {
  const response = decode(await tcb(['cloudrun', 'detail', '--service-name', config.serverName, ...common, '--json'], 'CloudBase configuration check'));
  const value = response.data || response;
  if (value.BaseInfo?.ServerName !== config.serverName || value.ServerConfig?.EnvId !== config.envId) throw new Error('CloudBase target does not match the configured Shanghai service.');
  return value;
}
function environment(service) {
  try { return typeof service.ServerConfig.EnvParams === 'string' ? JSON.parse(service.ServerConfig.EnvParams) : service.ServerConfig.EnvParams; }
  catch { throw new Error('The existing service configuration cannot be read safely.'); }
}
function preflight(service) {
  const env = environment(service);
  if (!env || env.CLOUDBASE_ENV_ID !== config.envId) throw new Error('The database environment does not match the deployment target.');
  for (const name of ['CLOUDBASE_APIKEY', 'CAMPUS_JWT_SECRET']) if (!env[name] || env[name] === '***') throw new Error(`Existing ${name} is missing or masked.`);
  if (env.CAMPUS_JWT_SECRET.length < 32) throw new Error('The existing login signing secret is too short.');
  if (env.CLOUDBASE_APIKEY === process.env.CLOUDBASE_DEPLOY_API_KEY) throw new Error('The CI credential must remain separate from the backend credential.');
  for (const profile of ['postgres', 'cloudbase', 'cloudbase-http']) if (!env.SPRING_PROFILES_ACTIVE?.split(',').includes(profile)) throw new Error('Required database profile is missing.');
  if (env.CAMPUS_SMS_PROVIDER !== config.requiredSmsProvider) throw new Error('The original SMS provider must remain enabled.');
  if (String(env.CAMPUS_SMS_ENABLED).toLowerCase() === 'false') throw new Error('The original SMS service must remain enabled.');
  for (const name of ['CAMPUS_SMS_ACCESS_KEY_ID', 'CAMPUS_SMS_ACCESS_KEY_SECRET', 'CAMPUS_SMS_SIGN_NAME', 'CAMPUS_SMS_LOGIN_TEMPLATE', 'CAMPUS_SMS_BIND_TEMPLATE']) {
    if (!env[name] || env[name] === '***') throw new Error(`Existing ${name} is missing or masked.`);
  }
  const ordered = Object.fromEntries(Object.keys(env).sort().map(key => [key, env[key]]));
  return crypto.createHash('sha256').update(JSON.stringify(ordered)).digest('hex');
}
async function main() {
  const key = process.env.CLOUDBASE_DEPLOY_API_KEY;
  if (!key) throw new Error('Configure the dedicated CLOUDBASE_DEPLOY_API_KEY GitHub Actions Secret.');
  await tcb(['login', '--cloudbase-api-key', key, ...common], 'CloudBase CI login');
  const before = await detail(), beforeEnvironment = preflight(before);
  if (process.argv.includes('--preflight-only')) { console.log('CI authentication and existing Shanghai configuration verified.'); return; }
  if (process.env.GITHUB_REF !== 'refs/heads/main') throw new Error('Only main may deploy production.');
  if (process.argv.includes('--small-upload-probe')) {
    const info = await api('tcb', 'DescribeCloudBaseBuildService', { EnvId: config.envId, ServiceName: config.serverName });
    await upload('', info, true);
    console.log('Tiny upload probe completed; no build or deployment was submitted.');
    return;
  }
  const source = path.resolve(process.env.CLOUDBASE_UPLOAD_DIRECTORY || '');
  if (!process.env.CLOUDBASE_UPLOAD_DIRECTORY || !fs.existsSync(path.join(source, 'Dockerfile'))) throw new Error('The compiled upload directory is missing.');
  console.log(`Deploying ${config.serverName} in ${config.region}. Existing runtime variables are preserved.`);
  await publish(source);
  const after = await detail();
  if (preflight(after) !== beforeEnvironment) throw new Error('Runtime configuration changed during deployment; inspect CloudBase before proceeding.');
  const versions = service => (service.OnlineVersionInfos || []).map(version => version.VersionName).sort().join(',');
  if (versions(after) === versions(before)) throw new Error('CloudBase did not activate a new service version; deployment was not completed.');
  for (let attempt = 0; attempt < 20; attempt++) {
    try {
      const [health, release, sms] = await Promise.all(['/healthz', '/deployment.json', '/api/wx/phone/config'].map(route => fetch(config.publicUrl + route, { headers: { 'cache-control': 'no-cache' }, signal: AbortSignal.timeout(30000) })));
      const smsConfig = sms.ok ? await sms.json() : null;
      if (health.ok && release.ok && sms.ok && (await health.json()).status === 'UP' && (await release.json()).commit === process.env.GITHUB_SHA && smsConfig?.data?.enabled === true && smsConfig.data.mode === config.requiredSmsProvider) {
        console.log(`Published ${process.env.GITHUB_SHA}: ${config.publicUrl}`);
        if (process.env.GITHUB_STEP_SUMMARY) fs.appendFileSync(process.env.GITHUB_STEP_SUMMARY, `Deployed commit \`${process.env.GITHUB_SHA}\` to [cou-campus](${config.publicUrl}). Health, commit and original SMS configuration verified.\n`);
        return;
      }
    } catch { /* Wait for the platform's routing and cold start to finish. */ }
    await new Promise(resolve => setTimeout(resolve, 5000));
  }
  throw new Error('Public release verification did not complete. Inspect CloudBase; the workflow does not claim success.');
}
main().catch(error => { console.error(error.message); process.exitCode = 1; });
