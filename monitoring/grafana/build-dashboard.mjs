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
    type: 'stat', title, description, datasource, gridPos: { x, y: 4, w: 4, h: 4 },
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
      '**SLO:** ≥99% завершений за последние 5 минут. **SLA:** ≥95% хороших минут за скользящий час. ' +
      '**Бюджет:** 3 плохие минуты.\n\n' +
      'До накопления около 65 минут истории статус SLA и бюджет не определяются. Пустой SLI означает отсутствие завершений. ' +
      'Независимые сценарии пробера и внутренние операции приложения показаны отдельно. Оранжевая линия — целевой порог.' } });
  stat('История часа', 'report_ready', 0, { mappings: [{ type: 'value', options: {
    0: { text: 'Накопление истории', color: 'yellow', index: 0 },
    1: { text: 'Полный час', color: 'green', index: 1 },
  } }] }, 'Окончательный отчёт доступен после часа оценок и 5 минут для первого окна SLI');
  stat('Данные пробера', 'coverage', 4, { mappings: binaryMappings('Нет свежих данных', 'Данные свежие') },
    'Проверяются scrape, независимые чтения API и свежесть всех пяти бизнес-сценариев');
  stat('SLA за час · цель 95%', 'report_sla_pct and (report_ready == 1)', 8,
    { unit: 'percent', decimals: 2, thresholds: thresholds(95, 'green'), noValue: 'Нужна история' },
    'Доля хороших минут за час; до полного периода не показывается как окончательный результат');
  stat('Статус SLA', 'sla_met', 12,
    { mappings: binaryMappings('Нарушен', 'Выполнен'), noValue: 'Нужна история' },
    'Три плохие минуты ещё допустимы; четыре нарушают SLA');
  stat('Остаток бюджета', 'budget_remaining_minutes', 16,
    { unit: 'suffix: мин', decimals: 1, noValue: 'Нужна история',
      thresholds: { mode: 'absolute', steps: [{ color: 'red', value: null }, { color: 'yellow', value: 0 }, { color: 'green', value: 1 }] } },
    '3 минус число плохих минут. Отрицательное значение означает превышение бюджета');
  stat('Плохих минут / 60', 'bad_points and (report_ready == 1)', 20,
    { noValue: 'Нужна история', thresholds: { mode: 'absolute', steps: [
      { color: 'green', value: null }, { color: 'yellow', value: 3 }, { color: 'red', value: 4 },
    ] } }, 'Все 60 оценок входят в знаменатель, включая минуты без необходимых наблюдений');

  row('Независимые бизнес-сценарии · основание учебного SLA', 8);
  businessSli('CRUD через API', 'probe_crud', 0, 9,
    'Создание, изменение и удаление с отдельным подтверждающим чтением. Срок одного сценария — 5 секунд');
  businessSli('Открытие инцидента ≤20 с', 'probe_open', 8, 9,
    'От переключения ресурса на HTTP 503 до DOWN и открытого инцидента этого сервиса');
  businessSli('Закрытие инцидента ≤15 с', 'probe_resolve', 16, 9,
    'От возврата HTTP 200 до UP и закрытия того же инцидента. Таймаут не превращается в успех позднее');

  row('Часовой SLA и бюджет ошибок', 17);
  plot('Выполнение SLA за час · цель ≥95%',
    [target(sloQuery('report_sla_pct and (report_ready == 1)'), 'SLA, %')], 0, 18, 12,
    { unit: 'percent', min: 0, max: 100, thresholds: thresholds(95) },
    'Скользящий час с шагом оценки 1 минута. Выбранный диапазон dashboard не меняет фиксированное окно SLA');
  plot('Остаток бюджета · 3 плохие минуты',
    [target(sloQuery('budget_remaining_minutes'), 'Остаток, мин')], 12, 18, 6,
    { unit: 'suffix: мин', thresholds: thresholds(0),
      custom: { drawStyle: 'line', lineInterpolation: 'stepBefore', lineWidth: 2, fillOpacity: 12,
        spanNulls: false, showPoints: 'never', thresholdsStyle: { mode: 'dashed' }, axisSoftMin: -1, axisSoftMax: 3 } },
    'Ноль — бюджет исчерпан. Отрицательные значения сохраняются и показывают превышение');
  plot('Оценка минуты · 1 хорошо / 0 плохо',
    [target(sloQuery('good_minute'), 'Хорошая минута')], 18, 18, 6,
    { min: 0, max: 1, decimals: 0, thresholds: thresholds(1, 'green'),
      custom: { drawStyle: 'line', lineInterpolation: 'stepBefore', lineWidth: 2, fillOpacity: 20,
        spanNulls: false, showPoints: 'never', thresholdsStyle: { mode: 'off' } } },
    'Одновременное выполнение всех трёх SLO, успешность чтений API и свежесть данных. Нет наблюдений — 0');

  row('Внутренние бизнес-SLI · все пользователи и наблюдаемые сервисы', 26);
  businessSli('Успешные операции с сервисами', 'app_crud', 0, 27,
    'Успехи / (успехи + технические сбои). Ошибки валидации, дубли и отсутствующий сервис исключены');
  businessSli('Своевременные открытия', 'app_open', 8, 27,
    'От первой проверки серии FAILURE до завершения транзакции. Неизвестное начало серии не считается успехом');
  businessSli('Своевременные закрытия', 'app_resolve', 16, 27,
    'От первой проверки серии SUCCESS до завершения транзакции. not_required исключён. При интервале 30 с возможен late');

  row('Исходные бизнес-метрики · прирост за 5 минут', 35);
  const appFilters = 'namespace="service-monitor",job="service-monitor-pods",application="service-monitor-app"';
  const workerFilters = 'namespace="service-monitor",job="service-monitor-pods",application="service-monitor-worker"';
  const probeFilters = 'namespace="service-monitor",job="service-monitor-pods",application="service-monitor-business-prober"';
  plot('Операции с сервисами', [
    target(`sum by (operation) (increase(service_monitor_service_operations_total{${appFilters}}[5m]))`, '{{operation}} · успех'),
    target(`sum by (operation) (increase(service_monitor_service_operation_failures_total{${appFilters}}[5m]))`, '{{operation}} · сбой', false, 'B'),
  ], 0, 36, 8, { min: 0, decimals: 0 });
  plot('Открытые и закрытые инциденты', [
    target(`sum(increase(service_monitor_incidents_opened_total{${workerFilters}}[5m]))`, 'Открыто'),
    target(`sum(increase(service_monitor_incidents_resolved_total{${workerFilters}}[5m]))`, 'Закрыто', false, 'B'),
  ], 8, 36, 8, { min: 0, decimals: 0 });
  const scenarioOutcomes = plot('Исходы бизнес-сценариев пробера',
    [target(`sum by (outcome) (increase(service_monitor_business_probe_scenario_outcomes_total{${probeFilters}}[5m]))`, '{{outcome}}')],
    16, 36, 8, { min: 0, decimals: 0 });

  row('Наблюдаемость · API и свежесть сценариев', 44);
  businessSli('Независимые чтения API', 'probe_api', 0, 45,
    'Чтение списка сервисов и инцидентов через Traefik с проверкой структуры JSON');
  plot('Возраст последнего результата сценария',
    [target(`time() - (max by (scenario) (default_rollup(service_monitor_business_probe_scenario_last_finished_timestamp_seconds{${probeFilters}}[60s])) > 0)`, '{{scenario}}')],
    8, 45, 8, { unit: 's', min: 0, thresholds: thresholds(180, 'red'), custom: { axisSoftMax: 180 } },
    'Порог свежести — 180 секунд. Нулевое начальное время означает, что сценарий ещё не завершался');
  const apiOutcomes = plot('Независимые чтения API · исходы за 5 минут',
    [target(`sum by (outcome) (increase(service_monitor_business_probe_api_checks_total{${probeFilters}}[5m]))`, '{{outcome}}')],
    16, 45, 8, { min: 0, decimals: 0 });
  for (const panel of [scenarioOutcomes, apiOutcomes]) {
    panel.fieldConfig.overrides = Object.entries({ on_time: 'green', timeout: 'orange', error: 'red' })
      .map(([name, color]) => ({ matcher: { id: 'byName', options: name },
        properties: [{ id: 'color', value: { mode: 'fixed', fixedColor: color } }] }));
  }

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
