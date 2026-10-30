import assert from 'node:assert/strict';
import test from 'node:test';
import { readConfig } from '../src/config.js';

test('default configuration matches the demo SLOs and application validation', () => {
  const config = readConfig({});
  assert.equal(config.openDeadlineMs, 20000);
  assert.equal(config.resolveDeadlineMs, 15000);
  assert.equal(config.serviceCheckIntervalSeconds, 5);
  assert.ok(config.serviceMaxResponseTimeMs < config.serviceTimeoutMs);
});

test('invalid deadlines, service settings and URLs fail startup', () => {
  for (const env of [
    { PROBER_OPEN_DEADLINE_MS: '0' }, { PROBER_POLL_INTERVAL_MS: '-1' },
    { PROBER_PORT: '65536' }, { PROBER_REQUEST_TIMEOUT_MS: 'NaN' },
    { PROBER_SERVICE_CHECK_INTERVAL_SECONDS: '4' },
    { PROBER_SERVICE_TIMEOUT_MS: '500', PROBER_SERVICE_MAX_RESPONSE_TIME_MS: '500' },
    { PROBER_API_BASE_URL: 'file:///tmp' }, { PROBER_API_BASE_URL: 'http://example.com/api' },
    { PROBER_API_BASE_URL: 'http://user:password@example.com' },
    { PROBER_TARGET_BASE_URL: 'http://example.com/?test=1' },
  ]) assert.throws(() => readConfig(env), JSON.stringify(env));
});
