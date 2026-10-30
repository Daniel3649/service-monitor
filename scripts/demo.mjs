import { execFile } from 'node:child_process';
import { promisify } from 'node:util';
import { mkdir, readFile, unlink, writeFile, appendFile } from 'node:fs/promises';
import { dirname, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';
import { randomUUID } from 'node:crypto';
import { setTimeout as delay } from 'node:timers/promises';

const executeFile = promisify(execFile);
const app = 'app-deployment';
const worker = 'worker-deployment';
export const scenarios = {
  normal: [],
  'crud-errors': [{ deployment: app, container: 'app', env: { APP_DEMO_ENABLED: 'true', APP_DEMO_CRUD_FAILURES: 'true' } }],
  'late-open': [{ deployment: worker, container: 'worker', env: {
    APP_MONITORING_FAILURE_THRESHOLD: '6', APP_MONITORING_RECOVERY_THRESHOLD: '2',
  } }],
  'late-resolve': [{ deployment: worker, container: 'worker', env: {
    APP_MONITORING_FAILURE_THRESHOLD: '3', APP_MONITORING_RECOVERY_THRESHOLD: '5',
  } }],
  'api-down': [{ deployment: app, replicas: 0 }],
  'worker-down': [{ deployment: worker, replicas: 0 }],
};

export function settings(env = process.env) {
  const durationSeconds = Number(env.DEMO_DURATION_SECONDS ?? 180);
  const scenario = env.DEMO_SCENARIO ?? 'normal';
  if (!Object.hasOwn(scenarios, scenario)) throw new Error(`Unknown scenario: ${scenario}`);
  if (!Number.isSafeInteger(durationSeconds) || durationSeconds < 1 || durationSeconds > 3600) {
    throw new Error('DEMO_DURATION_SECONDS must be an integer between 1 and 3600');
  }
  return {
    scenario, durationSeconds, context: env.DEMO_CONTEXT ?? 'minikube', namespace: env.DEMO_NAMESPACE ?? 'service-monitor',
    stateFile: resolve(env.DEMO_STATE_FILE ?? fileURLToPath(new URL('../.local/demo/state.json', import.meta.url))),
  };
}

export async function kubectl(args, options = {}) {
  return (await executeFile('kubectl', args, { timeout: 200_000, maxBuffer: 2 * 1024 * 1024, ...options })).stdout;
}

export class DemoController {
  constructor(config, execute = kubectl, log = async () => {}) {
    Object.assign(this, config, { execute, log });
  }

  async command(args, signal, scope = this) {
    return this.execute(['--context', scope.context, '--namespace', scope.namespace,
      `--request-timeout=${args[0] === 'rollout' ? '190s' : '10s'}`, ...args], { signal });
  }

  async event(phase, fields = {}) {
    try {
      await this.log({ timestamp: new Date().toISOString(), phase, ...fields });
    } catch (error) {
      process.stderr.write(`Could not write demo event ${phase}: ${error.message}\n`);
    }
  }

  async readState() {
    try {
      const state = JSON.parse(await readFile(this.stateFile, 'utf8'));
      if (state.version !== 1 || typeof state.id !== 'string' || !state.context || !state.namespace ||
          !Array.isArray(state.resources) || state.resources.some(resource => ![app, worker].includes(resource.deployment))) {
        throw new Error('Unsupported demo state file');
      }
      return state;
    } catch (error) {
      if (error.code === 'ENOENT') return null;
      throw error;
    }
  }

  async deployments(signal) {
    const result = JSON.parse(await this.command(['get', 'deployments', app, worker, 'business-prober-deployment', '-o', 'json'], signal));
    return new Map(result.items.map(deployment => [deployment.metadata.name, deployment]));
  }

  async status() {
    const deployments = await this.deployments();
    return {
      context: this.context, namespace: this.namespace, activeDemo: await this.readState(),
      deployments: [...deployments.values()].map(deployment => ({
        name: deployment.metadata.name, replicas: deployment.spec.replicas ?? 1,
        ready: deployment.status?.availableReplicas ?? 0,
        images: deployment.spec.template.spec.containers.map(container => container.image),
        overrides: deployment.spec.template.spec.containers.flatMap(container => (container.env ?? [])
          .filter(entry => ['APP_DEMO_ENABLED', 'APP_DEMO_CRUD_FAILURES', 'APP_MONITORING_FAILURE_THRESHOLD',
            'APP_MONITORING_RECOVERY_THRESHOLD'].includes(entry.name))),
      })),
    };
  }

  patch(resource, values) {
    const spec = {};
    if (values.replicas !== undefined) spec.replicas = values.replicas;
    if (values.env) {
      const env = values.env.map(entry => entry.$patch ? entry : {
        ...entry, value: entry.value ?? null, valueFrom: entry.valueFrom ?? null,
      });
      spec.template = { spec: { containers: [{ name: resource.container, env }] } };
    }
    return { spec };
  }

  async apply(resource, patch, signal, scope = this) {
    await this.command(['patch', 'deployment', resource.deployment, '--type=strategic', '--patch', JSON.stringify(patch)], signal, scope);
    await this.command(['rollout', 'status', `deployment/${resource.deployment}`, '--timeout=180s'], signal, scope);
  }

  async restore(expectedId) {
    const state = await this.readState();
    if (!state || (expectedId && expectedId !== state.id)) return;
    if (!expectedId && state.ownerPid) {
      let alive = true;
      try { process.kill(state.ownerPid, 0); } catch (error) { if (error.code === 'ESRCH') alive = false; else throw error; }
      if (alive) throw new Error('Demo process is still running; stop it with Ctrl+C to restore its settings');
    }
    await this.event('restoring', { scenario: state.scenario, context: state.context, namespace: state.namespace });
    for (const resource of [...state.resources].reverse()) {
      await this.apply(resource, this.patch(resource, resource.original), undefined, state);
    }
    await unlink(this.stateFile);
    await this.event('restored', { scenario: state.scenario });
  }

  async run(scenario, durationSeconds, signal, hold = delay) {
    if (!Object.hasOwn(scenarios, scenario)) throw new Error(`Unknown scenario: ${scenario}`);
    if (await this.readState()) throw new Error('A demo state already exists; finish that run or use make demo-restore after it exits');
    const deployments = await this.deployments(signal);
    for (const [name, deployment] of deployments) {
      const desired = deployment.spec.replicas ?? 1;
      if (desired < 1 || (deployment.status?.availableReplicas ?? 0) < desired) {
        throw new Error(`${name} must be ready before starting a demo`);
      }
    }
    const state = { version: 1, id: randomUUID(), ownerPid: process.pid, scenario,
      context: this.context, namespace: this.namespace, createdAt: new Date().toISOString(),
      resources: scenarios[scenario].map(change => {
        const original = {};
        const deployment = deployments.get(change.deployment);
        if (change.replicas !== undefined) original.replicas = deployment.spec.replicas ?? 1;
        if (change.env) {
          const container = deployment.spec.template.spec.containers.find(candidate => candidate.name === change.container);
          if (!container) throw new Error(`Container ${change.container} was not found`);
          original.env = Object.keys(change.env).map(name =>
            (container.env ?? []).find(entry => entry.name === name) ?? { name, $patch: 'delete' });
        }
        return { deployment: change.deployment, container: change.container, original };
      }),
    };
    await mkdir(dirname(this.stateFile), { recursive: true });
    await writeFile(this.stateFile, `${JSON.stringify(state, null, 2)}\n`, { flag: 'wx', mode: 0o600 });
    try {
      await this.event('prepared', { scenario, context: this.context, namespace: this.namespace });
      for (const change of scenarios[scenario]) {
        const env = change.env && Object.entries(change.env).map(([name, value]) => ({ name, value }));
        await this.apply(change, this.patch(change, { env, replicas: change.replicas }), signal);
      }
      await this.event('holding', { scenario, duration_seconds: durationSeconds });
      await hold(durationSeconds * 1000, undefined, { signal });
    } finally {
      await this.restore(state.id);
    }
  }
}

async function main() {
  const command = process.argv[2] ?? 'help';
  if (command === 'help' || command === '--help') {
    process.stdout.write('Commands: run, status, restore\nScenarios: normal, crud-errors, late-open, late-resolve, api-down, worker-down\nUse make demo-run SCENARIO=late-open DURATION=180\n');
    return;
  }
  if (!['run', 'status', 'restore'].includes(command)) throw new Error(`Unknown command: ${command}`);
  const config = settings();
  const eventsFile = resolve(dirname(config.stateFile), 'events.jsonl');
  const log = async event => {
    const line = `${JSON.stringify(event)}\n`;
    await mkdir(dirname(eventsFile), { recursive: true });
    await appendFile(eventsFile, line);
    process.stdout.write(line);
  };
  const controller = new DemoController(config, kubectl, log);
  if (command === 'status') {
    process.stdout.write(`${JSON.stringify(await controller.status(), null, 2)}\n`);
    return;
  }
  if (command === 'restore') return controller.restore();
  const shutdown = new AbortController();
  for (const [name, code] of [['SIGINT', 130], ['SIGTERM', 143]]) {
    process.on(name, () => { process.exitCode = code; shutdown.abort(); });
  }
  try {
    await controller.run(config.scenario, config.durationSeconds, shutdown.signal);
  } catch (error) {
    if (!shutdown.signal.aborted || await controller.readState()) throw error;
    await log({ timestamp: new Date().toISOString(), phase: 'interrupted' });
  }
}

if (process.argv[1] === fileURLToPath(import.meta.url)) {
  main().catch(error => {
    process.stderr.write(`${error.message}\nIf restoration failed, keep the state file and run make demo-restore after the process exits\n`);
    process.exitCode = 1;
  });
}
