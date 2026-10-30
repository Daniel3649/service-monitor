import assert from 'node:assert/strict';
import { readFile } from 'node:fs/promises';
import test from 'node:test';
import { buildDashboard, dashboardPath, datasource, sloQuery } from '../grafana/build-dashboard.mjs';

const dashboard = JSON.parse(await readFile(dashboardPath, 'utf8'));
const targets = dashboard.panels.flatMap(panel => panel.targets ?? []);

test('committed dashboard stays synchronized with the canonical SLI formulas and generator', () => {
  assert.deepEqual(dashboard, buildDashboard(), 'Run make grafana-dashboard after changing formulas or the builder');
});

test('all query panels explicitly use VictoriaMetrics while preserving the existing default logs source', () => {
  for (const panel of dashboard.panels.filter(panel => panel.targets)) {
    assert.deepEqual(panel.datasource, datasource);
    for (const target of panel.targets) assert.deepEqual(target.datasource, datasource);
  }
  assert.ok(targets.every(target => target.editorMode === 'code'));
});

test('three application and three independent business SLIs have matching SLO thresholds', () => {
  for (const name of ['app_crud', 'app_open', 'app_resolve', 'probe_crud', 'probe_open', 'probe_resolve']) {
    const panel = dashboard.panels.find(panel => panel.targets?.some(target => target.expr === sloQuery(`100 * ${name}`)));
    assert.ok(panel, name);
    assert.equal(panel.fieldConfig.defaults.unit, 'percent');
    assert.equal(panel.fieldConfig.defaults.thresholds.steps.at(-1).value, 99);
    assert.equal(panel.fieldConfig.defaults.custom.spanNulls, false);
  }
});

test('final SLA is hidden until a full reporting period is available', () => {
  const sla = dashboard.panels.find(panel => panel.title.startsWith('SLA за час'));
  assert.equal(sla.targets[0].expr, sloQuery('report_sla_pct and (report_ready == 1)'));
  assert.equal(sla.targets[0].instant, false);
  assert.equal(sla.targets[0].range, true);
  assert.equal(sla.fieldConfig.defaults.thresholds.steps.at(-1).value, 95);
  assert.equal(sla.fieldConfig.defaults.noValue, 'Нужна история');
  const state = dashboard.panels.find(panel => panel.title === 'Статус SLA');
  assert.equal(state.targets[0].expr, sloQuery('sla_met'));
  assert.equal(state.fieldConfig.defaults.noValue, 'Нужна история');
  assert.equal(state.targets[0].instant, true);
  assert.equal(state.fieldConfig.defaults.mappings.find(mapping => mapping.type === 'special').options.result.color, 'gray');
});

test('stable dashboard identity, minute evaluation and valid layout are preserved', () => {
  assert.equal(dashboard.uid, 'service-monitor-business-slo');
  assert.equal(dashboard.timepicker.nowDelay, '30s');
  assert.equal(new Set(dashboard.panels.map(panel => panel.id)).size, dashboard.panels.length);
  for (const panel of dashboard.panels) {
    assert.ok(panel.gridPos.x >= 0 && panel.gridPos.x + panel.gridPos.w <= 24);
    if (panel.type === 'timeseries') assert.equal(panel.interval, '1m');
  }
  for (let index = 0; index < dashboard.panels.length; index++) {
    const a = dashboard.panels[index].gridPos;
    for (const other of dashboard.panels.slice(index + 1)) {
      const b = other.gridPos;
      assert.ok(a.x + a.w <= b.x || b.x + b.w <= a.x || a.y + a.h <= b.y || b.y + b.h <= a.y,
        `Overlapping panels ${dashboard.panels[index].title} / ${other.title}`);
    }
  }
});

test('raw counters do not inherit Grafana threshold 80 and failures use explicit colors', () => {
  for (const panel of dashboard.panels.filter(panel => panel.type === 'timeseries' && !panel.fieldConfig.defaults.thresholds)) {
    assert.equal(panel.fieldConfig.defaults.custom.thresholdsStyle.mode, 'off', panel.title);
  }
  const operations = dashboard.panels.find(panel => panel.title === 'Операции с сервисами за 5 минут');
  const failure = operations.fieldConfig.overrides.find(override => override.matcher.options === '.*сбой');
  assert.equal(failure.properties[0].value.fixedColor, 'red');
});
