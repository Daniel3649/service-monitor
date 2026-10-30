// Synthetic samples for an isolated Grafana/VM smoke test; never import these into the real monitoring store.
export function dashboardFixture(anchor = Math.floor(Date.now() / 60000) * 60 - 120) {
  const lines = [];
  const start = anchor - 110 * 60;
  const counters = new Map();
  const counter = (key, amount) => {
    counters.set(key, (counters.get(key) ?? 0) + amount);
    return counters.get(key);
  };
  for (let index = 0; index <= 110 * 4; index++) {
    const timestamp = start + index * 15;
    const tick = index > 0 && index % 4 === 0;
    const failed = timestamp >= anchor - 12 * 60 && timestamp < anchor - 9 * 60;
    const sample = (name, application, labels, value) => {
      const all = { namespace: 'service-monitor', job: 'service-monitor-pods',
        grafana_test_fixture: 'business-slo', application, ...labels };
      lines.push(`${name}{${Object.entries(all).map(([key, val]) => `${key}="${val}"`).join(',')}} ${value} ${timestamp * 1000}`);
    };
    for (const operation of ['create', 'update', 'delete']) {
      const good = !failed || operation !== 'create';
      sample('service_monitor_service_operations_total', 'service-monitor-app', { operation },
        counter(`crud:${operation}`, tick && good ? 1 : 0));
      sample('service_monitor_service_operation_failures_total', 'service-monitor-app', { operation },
        counter(`crud-error:${operation}`, tick && !good ? 1 : 0));
    }
    sample('service_monitor_incidents_opened_total', 'service-monitor-worker', {}, counter('opened', tick && !failed ? 1 : 0));
    sample('service_monitor_incidents_resolved_total', 'service-monitor-worker', {}, counter('resolved', tick && !failed ? 1 : 0));
    for (const operation of ['open', 'resolve']) {
      for (const outcome of ['on_time', 'late', 'error', 'unobserved', 'not_required']) {
        sample('service_monitor_incident_operation_outcomes_total', 'service-monitor-worker', { operation, outcome },
          counter(`${operation}:${outcome}`, tick && outcome === (failed ? 'error' : 'on_time') ? 1 : 0));
      }
    }
    sample('up', 'service-monitor-business-prober', { app: 'business-prober' }, 1);
    sample('service_monitor_business_probe_api_last_finished_timestamp_seconds', 'service-monitor-business-prober', {}, timestamp);
    for (const outcome of ['on_time', 'timeout', 'error']) {
      sample('service_monitor_business_probe_api_checks_total', 'service-monitor-business-prober', { outcome },
        counter(`api:${outcome}`, tick && outcome === (failed ? 'error' : 'on_time') ? 12 : 0));
    }
    for (const scenario of ['create', 'update', 'delete', 'incident_open', 'incident_resolve']) {
      sample('service_monitor_business_probe_scenario_last_finished_timestamp_seconds', 'service-monitor-business-prober',
        { scenario }, timestamp);
      for (const outcome of ['on_time', 'timeout', 'error']) {
        const expected = failed ? scenario === 'incident_open' ? 'timeout' : 'error' : 'on_time';
        sample('service_monitor_business_probe_scenario_outcomes_total', 'service-monitor-business-prober', { scenario, outcome },
          counter(`probe:${scenario}:${outcome}`, tick && outcome === expected ? 1 : 0));
      }
    }
  }
  return { anchor, start, text: `${lines.join('\n')}\n` };
}
