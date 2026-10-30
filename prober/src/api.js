export class ProbeError extends Error {
  constructor(message, outcome = 'error', retryable = false) {
    super(message);
    this.outcome = outcome;
    this.retryable = retryable;
  }
}

export function requireContract(condition, message) {
  if (!condition) throw new ProbeError(message);
}

export class Api {
  constructor(config, shutdownSignal) {
    this.config = config;
    this.shutdownSignal = shutdownSignal;
  }

  async request(method, path, { body, expectedStatus = 200, signal } = {}) {
    const signals = [AbortSignal.timeout(this.config.requestTimeoutMs), this.shutdownSignal, signal].filter(Boolean);
    const combined = AbortSignal.any(signals);
    try {
      const response = await fetch(`${this.config.apiBaseUrl}${path}`, {
        method, redirect: 'error', signal: combined,
        headers: { Accept: 'application/json', ...(body ? { 'Content-Type': 'application/json' } : {}) },
        body: body ? JSON.stringify(body) : undefined,
      });
      if (response.status !== expectedStatus) {
        await response.body?.cancel();
        throw new ProbeError(`${method} ${path} returned HTTP ${response.status}, expected ${expectedStatus}`, 'error', true);
      }
      if (expectedStatus === 204) {
        await response.body?.cancel();
        return null;
      }
      if (!response.headers.get('content-type')?.includes('application/json')) {
        await response.body?.cancel();
        throw new ProbeError(`${method} ${path} did not return JSON`);
      }
      try {
        return await response.json();
      } catch (error) {
        if (combined.aborted) throw error;
        throw new ProbeError(`${method} ${path} returned invalid JSON`);
      }
    } catch (error) {
      if (error instanceof ProbeError) throw error;
      if (combined.aborted && !this.shutdownSignal?.aborted) {
        throw new ProbeError(`${method} ${path} timed out`, 'timeout', true);
      }
      throw new ProbeError(`${method} ${path} failed: ${error.message}`, 'error', true);
    }
  }
}

export function validateServices(value) {
  requireContract(Array.isArray(value) && value.every(service => Number.isSafeInteger(service?.id) &&
    service.id > 0 && typeof service.name === 'string' && typeof service.url === 'string' &&
    ['UNKNOWN', 'UP', 'DOWN', 'DEGRADED'].includes(service.status)), 'Invalid services list');
  return value;
}

export function validateIncidents(value) {
  const date = input => typeof input === 'string' && Number.isFinite(Date.parse(input));
  requireContract(Array.isArray(value) && value.every(incident => Number.isSafeInteger(incident?.id) && incident.id > 0 &&
    Number.isSafeInteger(incident.serviceId) && incident.serviceId > 0 && date(incident.startedAt) &&
    (incident.resolvedAt === null || (date(incident.resolvedAt) && Date.parse(incident.resolvedAt) >= Date.parse(incident.startedAt)))),
  'Invalid incidents list');
  return value;
}
