import assert from 'node:assert/strict';
import test from 'node:test';
import { mkdtemp, readFile, writeFile, rm, mkdir } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { spawn, execFile } from 'node:child_process';
import { promisify } from 'node:util';
import { once } from 'node:events';
import { fileURLToPath } from 'node:url';
import { DemoController, scenarios, settings } from '../demo.mjs';

function deployment(name, container, replicas) {
  return { apiVersion: 'apps/v1', kind: 'Deployment', metadata: { name },
    spec: { replicas, selector: { matchLabels: { app: container } },
      template: { metadata: { labels: { app: container } }, spec: { containers: [{
    name: container, image: 'service-monitor:test', env: [
      { name: 'UNRELATED_SETTING', value: 'preserve' },
      ...(container === 'worker' ? [
        { name: 'APP_MONITORING_FAILURE_THRESHOLD', value: '4' },
        { name: 'APP_MONITORING_RECOVERY_THRESHOLD', valueFrom: { configMapKeyRef: { name: 'worker-config', key: 'recovery' } } },
      ] : []),
    ], envFrom: [{ secretRef: { name: 'database-secrets' } }],
  }] } } }, status: { availableReplicas: replicas } };
}

async function fixture(context) {
  const directory = await mkdtemp(join(tmpdir(), 'service-monitor-demo-'));
  context.after(() => rm(directory, { recursive: true, force: true }));
  const data = new Map([
    ['app-deployment', deployment('app-deployment', 'app', 2)],
    ['worker-deployment', deployment('worker-deployment', 'worker', 3)],
    ['business-prober-deployment', deployment('business-prober-deployment', 'business-prober', 1)],
  ]);
  const original = structuredClone([...data]);
  const calls = [];
  const events = [];
  const config = { ...settings({}), stateFile: join(directory, 'state.json') };
  const execute = async (args, options = {}) => {
    options.signal?.throwIfAborted();
    calls.push(args);
    const offset = args.findIndex(value => ['get', 'patch', 'rollout'].includes(value));
    const command = args.slice(offset);
    if (command[0] === 'get') return JSON.stringify({ items: [...data.values()] });
    if (command[0] === 'patch') {
      const object = data.get(command[2]);
      const patch = JSON.parse(command[command.indexOf('--patch') + 1]);
      if (patch.spec.replicas !== undefined) object.spec.replicas = patch.spec.replicas;
      for (const container of patch.spec.template?.spec.containers ?? []) {
        const existing = object.spec.template.spec.containers.find(item => item.name === container.name);
        for (const entry of container.env) {
          const index = existing.env.findIndex(item => item.name === entry.name);
          if (entry.$patch === 'delete') {
            if (index >= 0) existing.env.splice(index, 1);
          } else {
            const merged = { ...(index >= 0 ? existing.env[index] : {}), ...entry };
            for (const [key, value] of Object.entries(merged)) if (value === null) delete merged[key];
            assert.ok(!(merged.value !== undefined && merged.valueFrom), 'EnvVar must not contain both value and valueFrom');
            if (index >= 0) existing.env[index] = merged;
            else existing.env.push(merged);
          }
        }
      }
    }
    return '';
  };
  const controller = new DemoController(config, execute, async event => events.push(event));
  return { directory, data, original, calls, events, config, execute, controller };
}

test('scenario and duration validation runs before any mutation', () => {
  assert.throws(() => settings({ DEMO_SCENARIO: 'unknown' }));
  for (const value of ['0', '-1', '3601', 'NaN']) assert.throws(() => settings({ DEMO_DURATION_SECONDS: value }));
  assert.equal(settings({}).context, 'minikube');
  assert.equal(settings({}).namespace, 'service-monitor');
});

for (const scenario of Object.keys(scenarios)) {
  test(`${scenario} restores original replicas, environment and valueFrom references`, async context => {
    const f = await fixture(context);
    await f.controller.run(scenario, 1, undefined, async () => {
      const state = await f.controller.readState();
      assert.equal(state.scenario, scenario);
      assert.ok(!JSON.stringify(state).includes('database-secrets'));
      for (const change of scenarios[scenario]) {
        const value = f.data.get(change.deployment);
        if (change.replicas !== undefined) assert.equal(value.spec.replicas, change.replicas);
        if (change.env) {
          const env = value.spec.template.spec.containers.find(item => item.name === change.container).env;
          for (const [name, expected] of Object.entries(change.env)) assert.equal(env.find(item => item.name === name).value, expected);
        }
      }
    });
    assert.deepEqual([...f.data], f.original);
    assert.equal(await f.controller.readState(), null);
    assert.ok(f.events.some(event => event.phase === 'restored'));
    for (const args of f.calls) assert.deepEqual(args.slice(0, 4), ['--context', 'minikube', '--namespace', 'service-monitor']);
  });
}

test('interruption of a running scenario restores settings with an independent cleanup signal', async context => {
  const f = await fixture(context);
  const shutdown = new AbortController();
  await assert.rejects(f.controller.run('late-open', 1, shutdown.signal, async () => {
    shutdown.abort();
    shutdown.signal.throwIfAborted();
  }), { name: 'AbortError' });
  assert.deepEqual([...f.data], f.original);
  assert.equal(await f.controller.readState(), null);
});

test('a rollout failure after the patch still restores the original settings', async context => {
  const f = await fixture(context);
  let failed = false;
  f.controller.execute = async (args, options) => {
    if (!failed && args.includes('rollout')) { failed = true; throw new Error('Rollout failed'); }
    return f.execute(args, options);
  };
  await assert.rejects(f.controller.run('crud-errors', 1, undefined, async () => {}), /Rollout failed/);
  assert.deepEqual([...f.data], f.original);
  assert.equal(await f.controller.readState(), null);
});

test('failed restoration preserves the snapshot and a later restore uses its original context', async context => {
  const f = await fixture(context);
  let restorationFailed = false;
  const execute = f.controller.execute;
  f.controller.execute = async (args, options) => {
    if (args.includes('--patch') && args.at(-1).includes('"$patch":"delete"')) {
      restorationFailed = true;
      throw new Error('Cluster unavailable during cleanup');
    }
    return execute(args, options);
  };
  await assert.rejects(f.controller.run('crud-errors', 1, undefined, async () => {}), /Cluster unavailable/);
  assert.ok(restorationFailed);
  const saved = await f.controller.readState();
  saved.ownerPid = 2_147_483_647;
  await writeFile(f.config.stateFile, JSON.stringify(saved));
  const recovery = new DemoController({ ...f.config, context: 'different-context', namespace: 'different-namespace' }, f.execute);
  await recovery.restore();
  assert.deepEqual([...f.data], f.original);
  assert.equal(await recovery.readState(), null);
  assert.equal(f.calls.at(-1)[1], 'minikube');
  assert.equal(f.calls.at(-1)[3], 'service-monitor');
});

test('an existing state prevents another scenario from overwriting its recovery information', async context => {
  const f = await fixture(context);
  await writeFile(f.config.stateFile, JSON.stringify({ version: 1, id: 'existing', context: 'minikube', namespace: 'service-monitor', resources: [] }));
  await assert.rejects(f.controller.run('api-down', 1), /state already exists/);
  assert.equal(f.calls.length, 0);
  assert.equal((await f.controller.readState()).id, 'existing');
});

test('a logging failure cannot prevent restoration', async context => {
  const f = await fixture(context);
  f.controller.log = async event => { if (event.phase === 'restoring') throw new Error('Log file unavailable'); };
  await f.controller.run('api-down', 1, undefined, async () => {});
  assert.deepEqual([...f.data], f.original);
  assert.equal(await f.controller.readState(), null);
});

test('an unavailable prerequisite deployment does not leave state or mutate the cluster', async context => {
  const f = await fixture(context);
  f.data.get('business-prober-deployment').status.availableReplicas = 0;
  await assert.rejects(f.controller.run('worker-down', 1), /must be ready/);
  assert.equal(await f.controller.readState(), null);
  assert.ok(!f.calls.some(args => args.includes('patch')));
});

for (const restorationFails of [false, true]) test(
  restorationFails ? 'CLI interruption reports a restoration failure and retains recovery state' :
    'actual CLI SIGINT restores scaled replicas before exiting', async context => {
  const f = await fixture(context);
  const bin = join(f.directory, 'bin');
  await mkdir(bin);
  const clusterFile = join(f.directory, 'cluster.json');
  await writeFile(clusterFile, JSON.stringify([...f.data.values()]));
  const executable = `#!/usr/bin/env node\nimport {readFileSync,writeFileSync} from 'node:fs';
const path=process.env.FAKE_CLUSTER_FILE;
const objects=JSON.parse(readFileSync(path,'utf8'));
const args=process.argv.slice(2);
if(args.includes('get'))process.stdout.write(JSON.stringify({items:objects}));
if(args.includes('patch')){
 const offset=args.indexOf('patch');
 const object=objects.find(item=>item.metadata.name===args[offset+2]);
 const replicas=JSON.parse(args[args.indexOf('--patch')+1]).spec.replicas;
 if(process.env.FAKE_RESTORE_FAILURE==='1' && replicas===2){process.stderr.write('Restore failed');process.exit(1);}
 object.spec.replicas=replicas;
 writeFileSync(path,JSON.stringify(objects));
}\n`;
  await writeFile(join(bin, 'kubectl'), executable, { mode: 0o755 });
  const child = spawn(process.execPath, [fileURLToPath(new URL('../demo.mjs', import.meta.url)), 'run'], {
    env: { ...process.env, PATH: `${bin}:${process.env.PATH}`, FAKE_CLUSTER_FILE: clusterFile,
      FAKE_RESTORE_FAILURE: restorationFails ? '1' : '',
      DEMO_STATE_FILE: f.config.stateFile, DEMO_SCENARIO: 'api-down', DEMO_DURATION_SECONDS: '60' },
    stdio: ['ignore', 'pipe', 'pipe'],
  });
  let stdout = '';
  let stderr = '';
  let interrupted = false;
  child.stdout.on('data', data => {
    stdout += data;
    if (!interrupted && stdout.includes('"phase":"holding"')) { interrupted = true; child.kill('SIGINT'); }
  });
  child.stderr.on('data', data => { stderr += data; });
  const timeout = setTimeout(() => child.kill('SIGKILL'), 10000);
  const [code, signal] = await once(child, 'close');
  clearTimeout(timeout);
  assert.equal(signal, null, stderr);
  if (restorationFails) {
    assert.equal(code, 1, stderr);
    assert.ok(await f.controller.readState());
    assert.ok(stderr.includes('make demo-restore'), stderr);
    return;
  }
  assert.equal(code, 130, stderr);
  assert.deepEqual(JSON.parse(await readFile(clusterFile, 'utf8')), f.original.map(([, object]) => object));
  assert.equal(await f.controller.readState(), null);
  assert.ok(stdout.includes('"phase":"restored"'), stdout);
});

test('actual kubectl strategic merge clears valueFrom and restores it without contacting a cluster', async context => {
  const f = await fixture(context);
  const path = join(f.directory, 'deployment.json');
  const original = f.data.get('worker-deployment');
  await writeFile(path, JSON.stringify(original));
  const apply = async env => {
    const patch = f.controller.patch({ container: 'worker' }, { env });
    const result = await promisify(execFile)('kubectl', [
      'patch', '--local', '-f', path, '--type=strategic', '--patch', JSON.stringify(patch), '-o', 'json',
    ]);
    await writeFile(path, result.stdout);
    return JSON.parse(result.stdout).spec.template.spec.containers[0].env;
  };
  try {
    const name = 'APP_MONITORING_RECOVERY_THRESHOLD';
    const active = (await apply([{ name, value: '5' }])).find(entry => entry.name === name);
    assert.equal(active.value, '5');
    assert.equal(active.valueFrom, undefined);
    const expected = original.spec.template.spec.containers[0].env.find(entry => entry.name === name);
    assert.deepEqual((await apply([expected])).find(entry => entry.name === name), expected);
  } catch (error) {
    if (error.code === 'ENOENT') context.skip('kubectl is not installed');
    else throw error;
  }
});
