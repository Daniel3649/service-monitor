import assert from 'node:assert/strict';
import { readFile } from 'node:fs/promises';
import test from 'node:test';

const vm = process.env.SLO_TEST_VM_URL;
const source = await readFile(new URL('../business-slo.metricsql', import.meta.url), 'utf8');
const anchor = Math.floor(Date.now() / 60000) * 60 - 120;
const prefix = `slo_${Date.now()}`;
const scenarios = ['create', 'update', 'delete', 'incident_open', 'incident_resolve'];
const cases = [
  'healthy', 'app-crud-error', 'app-open-late', 'app-open-error', 'app-resolve-unobserved',
  'counter-reset', 'no-events', 'missing-prober', 'prober-up-zero', 'stale-api', 'stale-scenarios',
  'probe-create-error', 'probe-open-timeout', 'probe-resolve-error', 'api-error', 'gap-scrapes',
  'three-bad-minutes', 'four-bad-minutes',
  'insufficient-history',
];

function data(kind) {
  const lines = [];
  for (let index = 0; index <= 65 * 4; index++) {
    const timestamp = anchor - 65 * 60 + index * 15;
    if (kind === 'insufficient-history' && timestamp < anchor - 6 * 60) continue;
    const count = kind === 'no-events' ? 0 : Math.floor(index / 4) % (kind === 'counter-reset' ? 20 : 10000);
    const sample = (name, application, labels, value) => {
      const all = { namespace: 'service-monitor', job: 'service-monitor-pods',
        sli_test_case: `${prefix}_${kind}`, application, ...labels };
      lines.push(`${name}{${Object.entries(all).map(([key, val]) => `${key}="${val}"`).join(',')}} ${value} ${timestamp * 1000}`);
    };
    sample('service_monitor_service_operations_total', 'service-monitor-app', { operation: 'create' }, count * 3);
    sample('service_monitor_service_operation_failures_total', 'service-monitor-app', { operation: 'create' }, kind === 'app-crud-error' ? count : 0);
    sample('service_monitor_incidents_opened_total', 'service-monitor-worker', {}, kind === 'app-open-error' ? 0 : count);
    sample('service_monitor_incidents_resolved_total', 'service-monitor-worker', {}, count);
    for (const operation of ['open', 'resolve']) {
      for (const outcome of ['on_time', 'late', 'error', 'unobserved', 'not_required']) {
        const result = operation === 'open' && kind === 'app-open-late' ? 'late' :
          operation === 'open' && kind === 'app-open-error' ? 'error' :
          operation === 'resolve' && kind === 'app-resolve-unobserved' ? 'unobserved' : 'on_time';
        sample('service_monitor_incident_operation_outcomes_total', 'service-monitor-worker',
          { operation, outcome }, outcome === result ? count : 0);
      }
    }
    if (kind === 'missing-prober' || (kind === 'gap-scrapes' && timestamp > anchor - 120)) continue;
    const badMinutes = kind === 'three-bad-minutes' ? 3 : kind === 'four-bad-minutes' ? 4 : 0;
    sample('up', 'service-monitor-business-prober', { app: 'business-prober' },
      kind === 'prober-up-zero' || (badMinutes && timestamp >= anchor - badMinutes * 60 && timestamp < anchor) ? 0 : 1);
    sample('service_monitor_business_probe_api_last_finished_timestamp_seconds', 'service-monitor-business-prober', {},
      timestamp - (kind === 'stale-api' ? 120 : 0));
    for (const outcome of ['on_time', 'timeout', 'error']) {
      sample('service_monitor_business_probe_api_checks_total', 'service-monitor-business-prober', { outcome },
        outcome === (kind === 'api-error' ? 'error' : 'on_time') ? count * 12 : 0);
    }
    for (const scenario of scenarios) {
      sample('service_monitor_business_probe_scenario_last_finished_timestamp_seconds', 'service-monitor-business-prober',
        { scenario }, timestamp - (kind === 'stale-scenarios' ? 300 : 0));
      const result = kind === 'probe-create-error' && scenario === 'create' ? 'error' :
        kind === 'probe-open-timeout' && scenario === 'incident_open' ? 'timeout' :
        kind === 'probe-resolve-error' && scenario === 'incident_resolve' ? 'error' : 'on_time';
      for (const outcome of ['on_time', 'timeout', 'error']) {
        sample('service_monitor_business_probe_scenario_outcomes_total', 'service-monitor-business-prober',
          { scenario, outcome }, outcome === result ? count : 0);
      }
    }
  }
  return `${lines.join('\n')}\n`;
}

async function query(kind, output) {
  const expression = source.replaceAll('namespace="service-monitor"',
    `namespace="service-monitor",sli_test_case="${prefix}_${kind}"`).replace(/\nreport_sla_pct\s*$/, `\n${output}\n`);
  const response = await fetch(`${vm}/api/v1/query`, {
    method: 'POST', body: new URLSearchParams({ query: expression, time: String(anchor), nocache: '1' }),
  });
  const body = await response.json();
  assert.equal(body.status, 'success', JSON.stringify(body));
  assert.ok(body.data.result.length <= 1, JSON.stringify(body));
  return body.data.result.length ? Number(body.data.result[0].value[1]) : null;
}

test('business SLO formulas against isolated VictoriaMetrics', { skip: !vm }, async context => {
  for (const kind of cases) {
    const response = await fetch(`${vm}/api/v1/import/prometheus`, {
      method: 'POST', headers: { 'Content-Type': 'text/plain' }, body: data(kind),
    });
    assert.equal(response.status, 204, await response.text());
  }
  const flushed = await fetch(`${vm}/internal/force_flush`, { method: 'POST' });
  assert.ok(flushed.ok, await flushed.text());

  await context.test('three existing business metric families produce valid application SLIs', async () => {
    for (const output of ['app_crud', 'app_open', 'app_resolve']) assert.equal(await query('healthy', output), 1);
    assert.equal(await query('app-crud-error', 'app_crud'), 0.75);
    assert.equal(await query('app-open-late', 'app_open'), 0);
    assert.equal(await query('app-open-error', 'app_open'), 0);
    assert.equal(await query('app-resolve-unobserved', 'app_resolve'), 0);
    assert.equal(await query('app-crud-error', 'probe_crud'), 1, 'Application and synthetic populations must remain separate');
  });
  await context.test('healthy hour and counter resets both meet SLA', async () => {
    for (const kind of ['healthy', 'counter-reset']) {
      assert.equal(await query(kind, 'report_points'), 60);
      assert.equal(await query(kind, 'report_sla_pct'), 100);
      assert.equal(await query(kind, 'sla_met'), 1);
      assert.equal(await query(kind, 'budget_remaining_minutes'), 3);
    }
  });
  await context.test('zero events and missing or stale measurements do not produce 100 percent', async () => {
    for (const kind of ['no-events', 'missing-prober', 'prober-up-zero', 'stale-api', 'stale-scenarios']) {
      assert.equal(await query(kind, 'good_minute'), 0, kind);
      assert.equal(await query(kind, 'report_sla_pct'), 0, kind);
    }
    assert.equal(await query('no-events', 'app_crud'), null);
    assert.equal(await query('no-events', 'probe_crud'), null);
  });
  await context.test('CRUD errors, incident timeouts, recovery errors and API failures violate SLA', async () => {
    for (const kind of ['probe-create-error', 'probe-open-timeout', 'probe-resolve-error', 'api-error']) {
      assert.equal(await query(kind, 'report_sla_pct'), 0, kind);
    }
  });
  await context.test('a gap in scraping makes the current minute bad', async () => {
    assert.equal(await query('gap-scrapes', 'coverage'), 0);
    assert.equal(await query('gap-scrapes', 'good_minute'), 0);
    assert.ok(await query('gap-scrapes', 'bad_points') >= 1);
  });
  await context.test('three bad minutes exhaust the budget and four breach SLA', async () => {
    assert.equal(await query('three-bad-minutes', 'bad_points'), 3);
    assert.equal(await query('three-bad-minutes', 'report_sla_pct'), 95);
    assert.equal(await query('three-bad-minutes', 'sla_met'), 1);
    assert.equal(await query('three-bad-minutes', 'budget_remaining_minutes'), 0);
    assert.equal(await query('four-bad-minutes', 'bad_points'), 4);
    assert.equal(await query('four-bad-minutes', 'sla_met'), 0);
    assert.equal(await query('four-bad-minutes', 'budget_remaining_minutes'), -1);
  });
  await context.test('a few minutes of successful probes cannot certify an entire hour', async () => {
    assert.equal(await query('insufficient-history', 'report_ready'), 0);
    assert.equal(await query('insufficient-history', 'sla_met'), null);
    assert.equal(await query('insufficient-history', 'budget_remaining_minutes'), null);
  });
});
