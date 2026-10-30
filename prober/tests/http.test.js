import assert from 'node:assert/strict';
import { createServer } from 'node:http';
import { once } from 'node:events';
import test from 'node:test';
import { Api, validateIncidents } from '../src/api.js';
import { readConfig } from '../src/config.js';
import { Metrics } from '../src/metrics.js';
import { createProbeServer, Target } from '../src/server.js';

async function listen(server, context) {
  server.listen(0, '127.0.0.1');
  await once(server, 'listening');
  context.after(async () => {
    server.closeAllConnections();
    await new Promise(resolve => server.close(resolve));
  });
  return `http://127.0.0.1:${server.address().port}`;
}

test('controlled target switches 200 to 503 and metrics stay available', async context => {
  const config = readConfig({});
  const metrics = new Metrics(config);
  const target = new Target();
  const url = await listen(createProbeServer(metrics, target), context);
  const token = '11111111-1111-1111-1111-111111111111';
  assert.equal((await fetch(`${url}/target/${token}`)).status, 200);
  target.fail(token);
  assert.equal((await fetch(`${url}/target/${token}`)).status, 503);
  assert.equal((await fetch(`${url}/healthz`)).status, 200);
  const response = await fetch(`${url}/metrics`);
  assert.match(response.headers.get('content-type'), /text\/plain; version=0.0.4/);
  assert.match(await response.text(), /target_requests_total\{application="service-monitor-business-prober",result="failure"\} 1/);
  target.recover(token);
  assert.equal((await fetch(`${url}/target/${token}`)).status, 200);
  assert.equal((await fetch(`${url}/target/not-a-token`)).status, 404);
  assert.equal((await fetch(`${url}/target/${token}`, { method: 'POST' })).status, 405);
});

test('API client rejects incorrect status, HTML, malformed JSON and redirects', async context => {
  const url = await listen(createServer((request, response) => {
    if (request.url === '/status') response.writeHead(503).end();
    if (request.url === '/html') response.writeHead(200, { 'Content-Type': 'text/html' }).end('<html>fallback</html>');
    if (request.url === '/json') response.writeHead(200, { 'Content-Type': 'application/json' }).end('{');
    if (request.url === '/redirect') response.writeHead(302, { Location: '/html' }).end();
    if (request.url === '/gone') response.writeHead(404, { 'Content-Type': 'application/json' }).end('{"code":"SERVICE_NOT_FOUND"}');
  }), context);
  const api = new Api({ ...readConfig({}), apiBaseUrl: url });
  for (const path of ['/status', '/html', '/json', '/redirect']) {
    await assert.rejects(api.request('GET', path));
  }
  assert.deepEqual(await api.request('GET', '/gone', { expectedStatus: 404 }), { code: 'SERVICE_NOT_FOUND' });
});

test('request timeout also applies while reading the response body', async context => {
  const url = await listen(createServer((request, response) => {
    response.writeHead(200, { 'Content-Type': 'application/json' });
    response.flushHeaders();
    response.write('{');
  }), context);
  const api = new Api({ ...readConfig({}), apiBaseUrl: url, requestTimeoutMs: 30 });
  await assert.rejects(api.request('GET', '/slow-body'), error => error.outcome === 'timeout');
});

test('invalid incident times or missing correlation fields fail validation', () => {
  assert.throws(() => validateIncidents([{ id: 1, serviceId: 1, startedAt: 'invalid', resolvedAt: null }]));
  assert.throws(() => validateIncidents([{ id: 1, startedAt: '2026-10-30T12:00:00Z', resolvedAt: null }]));
  assert.throws(() => validateIncidents([{ id: 1, serviceId: 1, startedAt: '2026-10-30T12:00:00Z', resolvedAt: '2026-10-30T11:00:00Z' }]));
});
