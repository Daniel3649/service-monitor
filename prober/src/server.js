import { createServer } from 'node:http';

export const TOKEN_PATTERN = '[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}';
const targetPath = new RegExp(`^/target/(${TOKEN_PATTERN})$`);

export class Target {
  #failed = new Set();
  fail(token) { this.#failed.add(token); }
  recover(token) { this.#failed.delete(token); }
  isFailed(token) { return this.#failed.has(token); }
}

export function createProbeServer(metrics, target) {
  return createServer((request, response) => {
    const path = new URL(request.url, 'http://localhost').pathname;
    if (!['GET', 'HEAD'].includes(request.method)) {
      response.writeHead(405, { Allow: 'GET, HEAD' }).end();
      return;
    }
    if (path === '/metrics') {
      response.writeHead(200, { 'Content-Type': 'text/plain; version=0.0.4; charset=utf-8' });
      response.end(request.method === 'HEAD' ? undefined : metrics.render());
    } else if (path === '/healthz') {
      response.writeHead(200, { 'Content-Type': 'application/json' }).end('{"status":"ok"}');
    } else {
      const match = path.match(targetPath);
      if (!match) {
        response.writeHead(404).end();
        return;
      }
      const failed = target.isFailed(match[1]);
      metrics.targetRequests[failed ? 'failure' : 'healthy']++;
      response.writeHead(failed ? 503 : 200, { 'Content-Type': 'application/json', 'Cache-Control': 'no-store' });
      response.end(request.method === 'HEAD' ? undefined : JSON.stringify({ status: failed ? 'failure' : 'ok' }));
    }
  });
}
