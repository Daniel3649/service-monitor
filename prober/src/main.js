import { once } from 'node:events';
import { setTimeout as delay } from 'node:timers/promises';
import { Api } from './api.js';
import { readConfig } from './config.js';
import { Metrics } from './metrics.js';
import { Runner } from './runner.js';
import { createProbeServer, Target } from './server.js';

const config = readConfig();
const runOnce = process.argv.includes('--once');
if (process.argv.slice(2).some(argument => argument !== '--once')) throw new Error('Usage: node src/main.js [--once]');
const shutdown = new AbortController();
const metrics = new Metrics(config);
const target = new Target();
const server = createProbeServer(metrics, target);
const log = (event, fields = {}) => process.stdout.write(`${JSON.stringify({
  timestamp: new Date().toISOString(), 'service.name': 'service-monitor-business-prober', event, ...fields,
})}\n`);
const runner = new Runner(config, new Api(config, shutdown.signal), metrics, target, shutdown.signal, log);

for (const signal of ['SIGTERM', 'SIGINT']) process.on(signal, () => shutdown.abort());
server.listen(config.port, '0.0.0.0');
await once(server, 'listening');
log('prober_started', { port: config.port, once: runOnce });

async function readLoop() {
  while (!shutdown.signal.aborted) {
    await runner.checkApi();
    await delay(config.apiCheckIntervalMs, undefined, { signal: shutdown.signal });
  }
}

async function scenarioLoop() {
  do {
    const success = await runner.runCycle();
    if (runOnce) {
      process.exitCode = success ? 0 : 1;
      shutdown.abort();
      return;
    }
    await delay(config.cycleIntervalMs, undefined, { signal: shutdown.signal });
  } while (!shutdown.signal.aborted);
}

try {
  await Promise.all([readLoop(), scenarioLoop()].map(promise => promise.catch(error => {
    if (!shutdown.signal.aborted) {
      log('prober_failed', { message: error.message });
      process.exitCode = 1;
      shutdown.abort();
    }
  })));
} finally {
  shutdown.abort();
  server.closeAllConnections();
  await new Promise(resolve => server.close(resolve));
  log('prober_stopped');
}
