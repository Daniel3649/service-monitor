import assert from 'node:assert/strict';
import { readFile, writeFile } from 'node:fs/promises';
import test from 'node:test';
import { dashboardFixture } from './grafana-fixture.mjs';

const vm = process.env.GRAFANA_TEST_VM_URL;
const grafana = process.env.GRAFANA_TEST_URL;
const dashboardPath = new URL('../grafana/service-monitor-business-slo.json', import.meta.url);

test('file-provisioned Grafana dashboard executes every query and handles incomplete history',
  { skip: !vm || !grafana }, async context => {
    const fixture = dashboardFixture();
    const cleared = await fetch(`${vm}/api/v1/admin/tsdb/delete_series`, {
      method: 'POST', body: new URLSearchParams({ 'match[]': '{grafana_test_fixture="business-slo"}' }),
    });
    assert.equal(cleared.status, 204, await cleared.text());
    const imported = await fetch(`${vm}/api/v1/import/prometheus`, {
      method: 'POST', headers: { 'Content-Type': 'text/plain' }, body: fixture.text,
    });
    assert.equal(imported.status, 204, await imported.text());
    assert.ok((await fetch(`${vm}/internal/force_flush`, { method: 'POST' })).ok);
    const document = await fetch(`${grafana}/api/dashboards/uid/service-monitor-business-slo`).then(response => response.json());
    assert.equal(document.meta.provisioned, true, JSON.stringify(document));
    assert.equal(document.dashboard.uid, 'service-monitor-business-slo');
    assert.equal(document.dashboard.panels.length, 16);
    const health = await fetch(`${grafana}/api/datasources/uid/victoriametrics/health`).then(response => response.json());
    assert.equal(health.status, 'OK', JSON.stringify(health));
    const dashboard = JSON.parse(await readFile(dashboardPath, 'utf8'));
    async function queryPanel(panel, end) {
      const response = await fetch(`${grafana}/api/ds/query`, {
        method: 'POST', headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ from: String((end - 3600) * 1000), to: String(end * 1000),
          queries: panel.targets.map(target => ({ ...target, intervalMs: 60000, maxDataPoints: 120 })) }),
      });
      const result = await response.json();
      assert.equal(response.status, 200, `${panel.title}: ${JSON.stringify(result)}`);
      for (const value of Object.values(result.results)) {
        assert.equal(value.error, undefined, `${panel.title}: ${JSON.stringify(value)}`);
      }
      return result;
    }
    const firstValue = result => result.results.A.frames?.[0]?.data.values[1]?.[0];
    await context.test('every metrics panel returns data through the provisioned data source', async () => {
      for (const panel of dashboard.panels.filter(panel => panel.targets)) {
        const result = await queryPanel(panel, fixture.anchor);
        assert.ok(result.results.A.frames?.length > 0, panel.title);
      }
    });
    await context.test('SLI recovery does not erase an SLA breach', async () => {
      for (const name of ['CRUD через API', 'Открытие инцидента ≤20 с', 'Закрытие инцидента ≤15 с']) {
        const panel = dashboard.panels.find(panel => panel.title === `${name} · SLO ≥99%`);
        const result = await queryPanel(panel, fixture.anchor);
        assert.equal(result.results.A.frames[0].data.values[1].at(-1), 100, name);
      }
      const status = dashboard.panels.find(panel => panel.title === 'Статус SLA');
      assert.equal(firstValue(await queryPanel(status, fixture.anchor)), 0);
      const sla = dashboard.panels.find(panel => panel.title.startsWith('SLA за час'));
      const result = await queryPanel(sla, fixture.anchor);
      assert.ok(result.results.A.frames[0].data.values[1].at(-1) < 95);
    });
    await context.test('incomplete history yields no final SLA value', async () => {
      const early = fixture.start + 6 * 60;
      const history = dashboard.panels.find(panel => panel.title === 'История часа');
      assert.equal(firstValue(await queryPanel(history, early)), 0);
      const sla = dashboard.panels.find(panel => panel.title.startsWith('SLA за час'));
      const result = await queryPanel(sla, early);
      const values = (result.results.A.frames ?? []).flatMap(frame => frame.data.values[1] ?? []);
      assert.equal(values.filter(value => typeof value === 'number' && Number.isFinite(value)).length, 0);
    });
    if (process.env.GRAFANA_TEST_TIMES_FILE) {
      await writeFile(process.env.GRAFANA_TEST_TIMES_FILE, JSON.stringify({
        anchor: fixture.anchor, early: fixture.start + 6 * 60,
      }));
    }
  });
