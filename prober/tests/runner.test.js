import assert from 'node:assert/strict';
import test from 'node:test';
import { setTimeout as delay } from 'node:timers/promises';
import { ProbeError } from '../src/api.js';
import { readConfig } from '../src/config.js';
import { Metrics, SCENARIOS } from '../src/metrics.js';
import { Runner } from '../src/runner.js';
import { Target } from '../src/server.js';

const orphanToken = '11111111-1111-1111-1111-111111111111';

function fixture(overrides = {}) {
  const config = { ...readConfig({}), openDeadlineMs: 40, resolveDeadlineMs: 40,
    settleTimeoutMs: 10, pollIntervalMs: 2, ...overrides };
  const target = new Target();
  const metrics = new Metrics(config);
  const services = new Map();
  const requests = [];
  let incident;
  const flags = { worker: true, wrongUpdate: false, wrongRecovery: false, lateOpen: false };
  const api = {
    async request(method, path, options = {}) {
      requests.push({ method, path, ...options });
      if (flags.unavailable || (flags.failCreate && method === 'POST')) {
        throw new ProbeError('HTTP 503', 'error', true);
      }
      if (method === 'GET' && path === '/api/services') return [...services.values()];
      if (method === 'GET' && path === '/api/incidents') return incident ? [incident] : [];
      if (method === 'POST') {
        const service = { ...options.body, id: 1, status: 'UNKNOWN' };
        services.set(1, service);
        if (flags.lostCreateResponse) throw new ProbeError('Request timed out', 'timeout', true);
        return { ...service };
      }
      const match = path.match(/^\/api\/services\/(\d+)(\/incidents)?$/);
      assert.ok(match, path);
      const id = Number(match[1]);
      const service = services.get(id);
      if (method === 'DELETE') { services.delete(id); return null; }
      if (!service) {
        if (options.expectedStatus === 404) return { code: 'SERVICE_NOT_FOUND' };
        throw new ProbeError('HTTP 404', 'error', true);
      }
      if (method === 'PUT') {
        if (!flags.wrongUpdate) Object.assign(service, options.body);
        return { ...service };
      }
      const token = service.url.split('/').at(-1);
      if (flags.worker && !flags.lateOpen && target.isFailed(token)) {
        incident ??= { id: 42, serviceId: id, startedAt: '2026-10-30T12:00:00Z', resolvedAt: null };
        service.status = 'DOWN';
      } else if (flags.worker && incident && !target.isFailed(token)) {
        service.status = 'UP';
        if (!flags.wrongRecovery) incident.resolvedAt = '2026-10-30T12:01:00Z';
      }
      if (match[2]) {
        if (flags.wrongRecovery && incident && !target.isFailed(token)) {
          return [incident, { ...incident, id: 43, resolvedAt: '2026-10-30T12:01:00Z' }];
        }
        return incident ? [incident] : [];
      }
      return { ...service };
    },
  };
  const runner = new Runner(config, api, metrics, target);
  return { config, target, metrics, services, requests, flags, api, runner };
}

test('complete cycle verifies persisted CRUD and the same incident through recovery', async () => {
  const f = fixture();
  assert.equal(await f.runner.runCycle(), true);
  assert.equal(f.services.size, 0);
  for (const scenario of SCENARIOS) {
    const state = f.metrics.scenarios.get(scenario);
    assert.equal(state.attempts, 1, scenario);
    assert.equal(state.outcomes.on_time, 1, scenario);
    assert.equal(state.inProgress, 0, scenario);
    assert.ok(state.lastSuccess > 0, scenario);
  }
  const created = f.requests.find(request => request.method === 'POST').body;
  assert.equal(f.target.isFailed(created.url.split('/').at(-1)), false);
  assert.equal(created.checkIntervalSeconds, 5);
  assert.ok(f.requests.some(request => request.expectedStatus === 404));
});

test('worker that never opens an incident produces one timeout and no fictitious recovery success', async () => {
  const f = fixture();
  f.flags.worker = false;
  assert.equal(await f.runner.runCycle(), false);
  const opened = f.metrics.scenarios.get('incident_open');
  assert.equal(opened.attempts, 1);
  assert.deepEqual(opened.outcomes, { on_time: 0, timeout: 1, error: 0 });
  const resolved = f.metrics.scenarios.get('incident_resolve');
  assert.equal(resolved.attempts, 0);
  assert.equal(resolved.skipped, 1);
  assert.equal(f.services.size, 0);
});

test('late incident does not turn the expired opening into a success or duplicate its result', async () => {
  const f = fixture({ settleTimeoutMs: 100 });
  f.flags.lateOpen = true;
  const finish = f.metrics.finish.bind(f.metrics);
  f.metrics.finish = (name, outcome, elapsed) => {
    finish(name, outcome, elapsed);
    if (name === 'incident_open' && outcome === 'timeout') f.flags.lateOpen = false;
  };
  assert.equal(await f.runner.runCycle(), false);
  assert.deepEqual(f.metrics.scenarios.get('incident_open').outcomes, { on_time: 0, timeout: 1, error: 0 });
  assert.equal(f.metrics.scenarios.get('incident_resolve').outcomes.on_time, 1);
});

test('another resolved incident cannot satisfy recovery of the original incident', async () => {
  const f = fixture();
  f.flags.wrongRecovery = true;
  assert.equal(await f.runner.runCycle(), false);
  assert.equal(f.metrics.scenarios.get('incident_resolve').outcomes.timeout, 1);
  assert.equal(f.metrics.scenarios.get('delete').outcomes.on_time, 1);
});

test('late recovery remains a timeout while its eventual completion is observed before cleanup', async () => {
  const f = fixture({ settleTimeoutMs: 100 });
  f.flags.wrongRecovery = true;
  const finish = f.metrics.finish.bind(f.metrics);
  f.metrics.finish = (name, outcome, elapsed) => {
    finish(name, outcome, elapsed);
    if (name === 'incident_resolve' && outcome === 'timeout') f.flags.wrongRecovery = false;
  };
  assert.equal(await f.runner.runCycle(), false);
  assert.deepEqual(f.metrics.scenarios.get('incident_resolve').outcomes, { on_time: 0, timeout: 1, error: 0 });
  assert.equal(f.metrics.scenarios.get('delete').outcomes.on_time, 1);
  assert.equal(f.services.size, 0);
});

test('update returning old data is an error and does not start an outage', async () => {
  const f = fixture();
  f.flags.wrongUpdate = true;
  assert.equal(await f.runner.runCycle(), false);
  assert.equal(f.metrics.scenarios.get('update').outcomes.error, 1);
  assert.equal(f.metrics.scenarios.get('incident_open').attempts, 0);
  assert.equal(f.metrics.scenarios.get('incident_open').skipped, 1);
  assert.equal(f.metrics.scenarios.get('delete').outcomes.on_time, 1);
});

test('application outage is visible in CRUD and the independent API checks', async () => {
  const f = fixture();
  f.flags.unavailable = true;
  assert.equal(await f.runner.runCycle(), false);
  await f.runner.checkApi();
  assert.equal(f.metrics.scenarios.get('create').outcomes.error, 1);
  assert.equal(f.metrics.scenarios.get('incident_open').attempts, 0);
  assert.equal(f.metrics.scenarios.get('incident_open').skipped, 1);
  assert.equal(f.metrics.apiChecks.error, 1);
  assert.equal(f.metrics.apiLastSuccess, 0);
});

test('cleanup only deletes resources with both matching ownership name and target URL', async () => {
  const f = fixture();
  const owned = { id: 2, name: `sli-prober-${orphanToken}-updated`,
    url: `${f.config.targetBaseUrl}/target/${orphanToken}`, status: 'UP' };
  f.services.set(2, owned);
  f.services.set(3, { ...owned, id: 3, url: 'https://example.com' });
  f.services.set(4, { ...owned, id: 4, name: 'User service' });
  await f.runner.cleanupOrphans();
  assert.deepEqual([...f.services.keys()], [3, 4]);
});

test('a committed creation with a lost response is cleaned up on the next pass', async () => {
  const f = fixture();
  f.flags.lostCreateResponse = true;
  assert.equal(await f.runner.runCycle(), false);
  assert.equal(f.metrics.scenarios.get('create').outcomes.timeout, 1);
  assert.equal(f.services.size, 1);
  await f.runner.cleanupOrphans();
  assert.equal(f.services.size, 0);
});

test('a result observed after the monotonic deadline is not successful', async () => {
  const f = fixture();
  const result = await f.runner.scenario('create', 10, async () => {
    await delay(20);
    return 'late';
  });
  assert.equal(result.outcome, 'timeout');
  assert.equal(f.metrics.scenarios.get('create').outcomes.timeout, 1);
});

test('histograms have cumulative deadline and infinity buckets and bounded labels', async () => {
  const f = fixture();
  await f.runner.runCycle();
  const exported = f.metrics.render();
  const labels = 'application="service-monitor-business-prober",scenario="incident_open",outcome="on_time"';
  assert.ok(exported.includes(`scenario_duration_seconds_bucket{${labels},le="0.04"} 1`));
  assert.ok(exported.includes(`scenario_duration_seconds_bucket{${labels},le="+Inf"} 1`));
  assert.ok(exported.includes(`scenario_duration_seconds_count{${labels}} 1`));
  assert.ok(!exported.includes('service_id=') && !exported.includes('url=') && !exported.includes('token='));
});
