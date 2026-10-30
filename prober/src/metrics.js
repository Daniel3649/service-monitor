export const SCENARIOS = ['create', 'update', 'incident_open', 'incident_resolve', 'delete'];
export const OUTCOMES = ['on_time', 'timeout', 'error'];

export class Metrics {
  constructor(config) {
    this.scenarios = new Map(SCENARIOS.map(name => [name, {
      attempts: 0, skipped: 0, inProgress: 0, lastSuccess: 0, lastFinished: 0,
      outcomes: Object.fromEntries(OUTCOMES.map(outcome => [outcome, 0])),
      durations: Object.fromEntries(OUTCOMES.map(outcome => [outcome, { count: 0, sum: 0, within: 0 }])),
      deadline: (name === 'incident_open' ? config.openDeadlineMs :
        name === 'incident_resolve' ? config.resolveDeadlineMs : config.crudDeadlineMs) / 1000,
    }]));
    this.apiChecks = Object.fromEntries(OUTCOMES.map(outcome => [outcome, 0]));
    this.apiLastSuccess = 0;
    this.apiLastFinished = 0;
    this.targetRequests = { healthy: 0, failure: 0 };
    this.cleanupErrors = 0;
    this.cycleFinished = 0;
  }

  start(name) {
    const state = this.scenarios.get(name);
    state.attempts++;
    state.inProgress++;
  }

  finish(name, outcome, elapsedMs) {
    const state = this.scenarios.get(name);
    state.outcomes[outcome]++;
    state.inProgress--;
    state.lastFinished = Date.now() / 1000;
    if (outcome === 'on_time') state.lastSuccess = state.lastFinished;
    const duration = state.durations[outcome];
    duration.count++;
    duration.sum += elapsedMs / 1000;
    if (elapsedMs / 1000 <= state.deadline) duration.within++;
  }

  skip(name) { this.scenarios.get(name).skipped++; }

  recordApi(outcome) {
    this.apiChecks[outcome]++;
    this.apiLastFinished = Date.now() / 1000;
    if (outcome === 'on_time') this.apiLastSuccess = this.apiLastFinished;
  }

  render() {
    const lines = [];
    const family = (suffix, type, description) => {
      const name = `service_monitor_business_probe_${suffix}`;
      lines.push(`# HELP ${name} ${description}`, `# TYPE ${name} ${type}`);
      return name;
    };
    const sample = (name, labels, value) => {
      const pairs = Object.entries({ application: 'service-monitor-business-prober', ...labels })
        .map(([key, val]) => `${key}="${val}"`).join(',');
      lines.push(`${name}{${pairs}} ${value}`);
    };
    for (const [suffix, type, field, description] of [
      ['scenario_attempts_total', 'counter', 'attempts', 'Started business scenarios'],
      ['scenario_skipped_total', 'counter', 'skipped', 'Scenarios not started because their prerequisites failed'],
      ['scenario_in_progress', 'gauge', 'inProgress', 'Currently running business scenarios'],
      ['scenario_last_success_timestamp_seconds', 'gauge', 'lastSuccess', 'Last timely success, or zero if never successful'],
      ['scenario_last_finished_timestamp_seconds', 'gauge', 'lastFinished', 'Last terminal result, or zero if never run'],
    ]) {
      const name = family(suffix, type, description);
      for (const [scenario, state] of this.scenarios) sample(name, { scenario }, state[field]);
    }
    const outcomes = family('scenario_outcomes_total', 'counter', 'Terminal business scenario outcomes');
    for (const [scenario, state] of this.scenarios) {
      for (const outcome of OUTCOMES) sample(outcomes, { scenario, outcome }, state.outcomes[outcome]);
    }
    const histogram = family('scenario_duration_seconds', 'histogram', 'Elapsed time to business scenario terminal result');
    for (const [scenario, state] of this.scenarios) {
      for (const outcome of OUTCOMES) {
        const duration = state.durations[outcome];
        sample(`${histogram}_bucket`, { scenario, outcome, le: String(state.deadline) }, duration.within);
        sample(`${histogram}_bucket`, { scenario, outcome, le: '+Inf' }, duration.count);
        sample(`${histogram}_count`, { scenario, outcome }, duration.count);
        sample(`${histogram}_sum`, { scenario, outcome }, duration.sum);
      }
    }
    const api = family('api_checks_total', 'counter', 'Independent reads of services and incidents through the application entrypoint');
    for (const outcome of OUTCOMES) sample(api, { outcome }, this.apiChecks[outcome]);
    sample(family('api_last_success_timestamp_seconds', 'gauge', 'Last successful API read check'), {}, this.apiLastSuccess);
    sample(family('api_last_finished_timestamp_seconds', 'gauge', 'Last API read check result'), {}, this.apiLastFinished);
    const targets = family('target_requests_total', 'counter', 'Worker requests to the controlled target');
    for (const [result, count] of Object.entries(this.targetRequests)) sample(targets, { result }, count);
    sample(family('cleanup_errors_total', 'counter', 'Failed cleanup passes for prober-owned services'), {}, this.cleanupErrors);
    sample(family('cycle_last_finished_timestamp_seconds', 'gauge', 'Last completed scenario cycle'), {}, this.cycleFinished);
    return `${lines.join('\n')}\n`;
  }
}
