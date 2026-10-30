export function readConfig(env = process.env) {
  const integer = (name, fallback, minimum = 1) => {
    const value = Number(env[name] ?? fallback);
    if (!Number.isSafeInteger(value) || value < minimum || value > 2_147_483_647) {
      throw new Error(`${name} must be an integer between ${minimum} and 2147483647`);
    }
    return value;
  };
  const baseUrl = (name, fallback) => {
    const url = new URL(env[name] ?? fallback);
    if (!['http:', 'https:'].includes(url.protocol) || url.username || url.password ||
        url.search || url.hash || url.pathname !== '/') {
      throw new Error(`${name} must be an HTTP(S) origin without credentials, path, query or fragment`);
    }
    return url.origin;
  };
  const config = {
    port: integer('PROBER_PORT', 9500),
    apiBaseUrl: baseUrl('PROBER_API_BASE_URL', 'http://127.0.0.1:8080'),
    targetBaseUrl: baseUrl('PROBER_TARGET_BASE_URL', 'http://127.0.0.1:9500'),
    requestTimeoutMs: integer('PROBER_REQUEST_TIMEOUT_MS', 2000),
    crudDeadlineMs: integer('PROBER_CRUD_DEADLINE_MS', 5000),
    openDeadlineMs: integer('PROBER_OPEN_DEADLINE_MS', 20000),
    resolveDeadlineMs: integer('PROBER_RESOLVE_DEADLINE_MS', 15000),
    settleTimeoutMs: integer('PROBER_SETTLE_TIMEOUT_MS', 20000),
    pollIntervalMs: integer('PROBER_POLL_INTERVAL_MS', 500),
    apiCheckIntervalMs: integer('PROBER_API_CHECK_INTERVAL_MS', 5000),
    cycleIntervalMs: integer('PROBER_CYCLE_INTERVAL_MS', 30000),
    serviceCheckIntervalSeconds: integer('PROBER_SERVICE_CHECK_INTERVAL_SECONDS', 5, 5),
    serviceTimeoutMs: integer('PROBER_SERVICE_TIMEOUT_MS', 1000),
    serviceMaxResponseTimeMs: integer('PROBER_SERVICE_MAX_RESPONSE_TIME_MS', 500),
  };
  if (config.port > 65535 || config.serviceMaxResponseTimeMs >= config.serviceTimeoutMs) {
    throw new Error('Invalid port or service response time must be smaller than its timeout');
  }
  return config;
}
