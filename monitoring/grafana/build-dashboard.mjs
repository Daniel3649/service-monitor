import { readFile, writeFile } from 'node:fs/promises';
import { fileURLToPath } from 'node:url';

export const dashboardPath = new URL('./service-monitor-business-slo.json', import.meta.url);
export const datasource = { type: 'prometheus', uid: 'victoriametrics' };
const canonical = await readFile(new URL('../business-slo.metricsql', import.meta.url), 'utf8');

export function sloQuery(output) {
  if (!canonical.endsWith('report_sla_pct\n')) throw new Error('Unexpected canonical MetricsQL output');
  return canonical.replace(/report_sla_pct\n$/, `${output}\n`);
}

export function buildDashboard() {
  const panels = [];
  let id = 0;
  const add = panel => {
    panels.push({ id: ++id, ...panel });
    return panels.at(-1);
  };
  const target = (expr, legendFormat, instant = false, refId = 'A') => ({
    refId, datasource, editorMode: 'code', expr, legendFormat, instant, range: !instant,
  });
  const thresholds = (value, color = 'orange') => ({
    mode: 'absolute', steps: [{ color: 'red', value: null }, { color, value }],
  });
  const binaryMappings = (bad, good) => [{ type: 'value', options: {
    0: { text: bad, color: 'red', index: 0 }, 1: { text: good, color: 'green', index: 1 },
  } }];
  const row = (title, y) => add({ type: 'row', title, collapsed: false, panels: [], gridPos: { x: 0, y, w: 24, h: 1 } });
  const stat = (title, output, x, defaults, description) => add({
    type: 'stat', title, description, datasource, gridPos: { x, y: 4, w: 8, h: 4 },
    targets: [target(sloQuery(output), title, true)],
    fieldConfig: { defaults: { unit: 'none', decimals: 0, noValue: 'Нет данных', ...defaults,
      mappings: [...(defaults.mappings ?? []), { type: 'special', options: { match: 'null',
        result: { text: defaults.noValue ?? 'Нет данных', color: 'gray', index: 2 } } }],
    }, overrides: [] },
    options: { colorMode: 'value', graphMode: 'none', justifyMode: 'auto', orientation: 'horizontal',
      textMode: 'auto', reduceOptions: { values: false, calcs: ['last'], fields: '' } },
  });
  const plot = (title, targets, x, y, w = 8, defaults = {}, description = '') => add({
    type: 'timeseries', title, description, datasource, gridPos: { x, y, w, h: 8 },
    targets, maxDataPoints: 1200, interval: '1m',
    fieldConfig: { defaults: {
      unit: 'short', decimals: 2, noValue: 'Нет данных', color: { mode: 'palette-classic' },
      ...defaults,
      custom: { drawStyle: 'line', lineInterpolation: 'linear', lineWidth: 2, fillOpacity: 8,
        showPoints: 'never', spanNulls: false, axisPlacement: 'auto',
        thresholdsStyle: { mode: defaults.thresholds ? 'dashed' : 'off' }, ...defaults.custom },
    }, overrides: [] },
    options: { tooltip: { mode: 'multi', sort: 'desc' },
      legend: { displayMode: 'list', placement: 'bottom', calcs: [] } },
  });
  const percent = { unit: 'percent', min: 0, max: 100, thresholds: thresholds(99) };
  const businessSli = (title, output, x, y, description) =>
    plot(`${title} · SLO ≥99%`, [target(sloQuery(`100 * ${output}`), 'SLI, %')], x, y, 8, percent, description);

  add({ type: 'text', title: 'Service Monitor · бизнес-SLI / SLO / SLA',
    gridPos: { x: 0, y: 0, w: 24, h: 4 }, options: { mode: 'markdown', content:
      '**SLO:** ≥99% за последние 5 минут. **SLA:** ≥95% хороших минут за скользящий час.\n\n' +
      'Первые три графика используют бизнес-метрики приложения из предыдущего задания. ' +
      'Следующие три — независимые проверки пробера, на которых основан SLA. ' +
      'До накопления около 65 минут истории статус SLA не определён. Пустой SLI означает отсутствие событий.' } });
  stat('История часа', 'report_ready', 0, { mappings: binaryMappings('Накопление истории', 'Полный час') },
    'Час оценок и 5 минут для первого окна SLI');
  stat('Данные пробера', 'coverage', 8, { mappings: binaryMappings('Нет свежих данных', 'Данные свежие') },
    'Проверяются scrape, независимые чтения API и свежесть всех пяти бизнес-сценариев');
  stat('Статус SLA', 'sla_met', 16, { mappings: binaryMappings('Нарушен', 'Выполнен'), noValue: 'Нужна история' },
    'SLA ≥95% хороших минут за час. До полного периода итог не определяется');

  row('Бизнес-SLI приложения · метрики из предыдущего задания', 8);
  businessSli('Успешные операции с сервисами', 'app_crud', 0, 9,
    'Успехи / (успехи + технические сбои). Ошибки валидации, дубли и отсутствующий сервис исключены');
  businessSli('Своевременные открытия', 'app_open', 8, 9,
    'От первой проверки серии FAILURE до commit. Неизвестное начало не считается успехом');
  businessSli('Своевременные закрытия', 'app_resolve', 16, 9,
    'От первой проверки серии SUCCESS до commit. not_required исключён');

  row('Независимые проверки пробера · основание SLA', 17);
  businessSli('CRUD через API', 'probe_crud', 0, 18,
    'Создание, изменение и удаление с подтверждающим чтением. Срок каждого сценария — 5 секунд');
  businessSli('Открытие инцидента ≤20 с', 'probe_open', 8, 18,
    'От HTTP 503 на тестовом ресурсе до DOWN и открытого инцидента');
  businessSli('Закрытие инцидента ≤15 с', 'probe_resolve', 16, 18,
    'От HTTP 200 до UP и закрытия того же инцидента. Позднее завершение сохраняет timeout');

  row('SLA и исходные бизнес-метрики', 26);
  plot('SLA за час · цель ≥95%', [target(sloQuery('report_sla_pct and (report_ready == 1)'), 'SLA, %')],
    0, 27, 12, { unit: 'percent', min: 0, max: 100, thresholds: thresholds(95), noValue: 'Нужна история' },
    'Доля хороших минут за скользящий час. До полного периода итог не определяется');
  const appFilters = 'namespace="service-monitor",job="service-monitor-pods",application="service-monitor-app"';
  const workerFilters = 'namespace="service-monitor",job="service-monitor-pods",application="service-monitor-worker"';
  const operations = plot('Операции с сервисами за 5 минут', [
    target(`sum by (operation) (increase(service_monitor_service_operations_total{${appFilters}}[5m]))`, '{{operation}} · успех'),
    target(`sum by (operation) (increase(service_monitor_service_operation_failures_total{${appFilters}}[5m]))`, '{{operation}} · сбой', false, 'B'),
  ], 12, 27, 6, { min: 0, decimals: 0 });
  operations.fieldConfig.overrides = [{ matcher: { id: 'byRegexp', options: '.*сбой' },
    properties: [{ id: 'color', value: { mode: 'fixed', fixedColor: 'red' } }] }];
  plot('Инциденты за 5 минут', [
    target(`sum(increase(service_monitor_incidents_opened_total{${workerFilters}}[5m]))`, 'Открыто'),
    target(`sum(increase(service_monitor_incidents_resolved_total{${workerFilters}}[5m]))`, 'Закрыто', false, 'B'),
  ], 18, 27, 6, { min: 0, decimals: 0 });

  return {
    uid: 'service-monitor-business-slo', title: 'Service Monitor · Business SLI / SLO / SLA',
    description: 'Три бизнес-функции: CRUD, обнаружение отказа и подтверждение восстановления. SLO 99%, SLA 95%, бюджет 3 минуты',
    schemaVersion: 41, version: 1, editable: false, tags: ['service-monitor', 'business', 'sli', 'slo', 'sla'],
    timezone: 'browser', refresh: '15s', time: { from: 'now-2h', to: 'now' },
    timepicker: { nowDelay: '30s', refresh_intervals: ['15s', '30s', '1m', '5m'] },
    templating: { list: [] }, annotations: { list: [] }, links: [], panels,
  };
}

if (process.argv[1] === fileURLToPath(import.meta.url)) {
  await writeFile(dashboardPath, `${JSON.stringify(buildDashboard(), null, 2)}\n`);
  process.stdout.write('Updated monitoring/grafana/service-monitor-business-slo.json\n');
}
