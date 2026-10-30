import { randomUUID } from 'node:crypto';
import { setTimeout as delay } from 'node:timers/promises';
import { performance } from 'node:perf_hooks';
import { ProbeError, requireContract, validateIncidents, validateServices } from './api.js';
import { TOKEN_PATTERN } from './server.js';

const ownedName = new RegExp(`^sli-prober-(${TOKEN_PATTERN})(?:-updated)?$`);

export class Runner {
  constructor(config, api, metrics, target, shutdownSignal, log = () => {}) {
    Object.assign(this, { config, api, metrics, target, shutdownSignal, log });
  }

  deadline(milliseconds) {
    return AbortSignal.any([AbortSignal.timeout(milliseconds), this.shutdownSignal].filter(Boolean));
  }

  async scenario(name, deadlineMs, action) {
    const started = performance.now();
    const signal = this.deadline(deadlineMs);
    this.metrics.start(name);
    this.log('scenario_started', { scenario: name });
    let value;
    let outcome = 'on_time';
    try {
      value = await action(signal);
      if (signal.aborted || performance.now() - started > deadlineMs) {
        throw new ProbeError('Scenario deadline exceeded', 'timeout');
      }
    } catch (error) {
      outcome = signal.aborted && !this.shutdownSignal?.aborted ? 'timeout' : error.outcome ?? 'error';
      this.log('scenario_failed', { scenario: name, outcome, message: error.message });
    }
    const elapsed = performance.now() - started;
    this.metrics.finish(name, outcome, elapsed);
    this.log('scenario_finished', { scenario: name, outcome, elapsed_ms: Math.round(elapsed) });
    return { ok: outcome === 'on_time', outcome, value };
  }

  async poll(condition, signal) {
    while (true) {
      signal.throwIfAborted();
      try {
        const value = await condition(signal);
        if (value) return value;
      } catch (error) {
        if (!error.retryable) throw error;
      }
      await delay(this.config.pollIntervalMs, undefined, { signal });
    }
  }

  validateService(value, expected, id = value?.id) {
    requireContract(Number.isSafeInteger(id) && id > 0 && value?.id === id &&
      Object.entries(expected).every(([key, wanted]) => value[key] === wanted), 'Service settings were not persisted correctly');
    requireContract(['UNKNOWN', 'UP', 'DOWN', 'DEGRADED'].includes(value.status), 'Invalid service status');
    return value;
  }

  async incidentState(serviceId, signal) {
    const [incidents, service] = await Promise.all([
      this.api.request('GET', `/api/services/${serviceId}/incidents`, { signal }),
      this.api.request('GET', `/api/services/${serviceId}`, { signal }),
    ]);
    validateIncidents(incidents);
    requireContract(service?.id === serviceId && ['UNKNOWN', 'UP', 'DOWN', 'DEGRADED'].includes(service.status), 'Invalid monitored service state');
    requireContract(incidents.every(incident => incident.serviceId === serviceId), 'Incident belongs to another service');
    return { incidents, service };
  }

  async waitForOpen(serviceId, signal) {
    return this.poll(async currentSignal => {
      const { incidents, service } = await this.incidentState(serviceId, currentSignal);
      const open = incidents.filter(incident => incident.resolvedAt === null);
      requireContract(open.length <= 1, 'Multiple open incidents for one service');
      return service.status === 'DOWN' && open.length === 1 ? open[0] : null;
    }, signal);
  }

  async waitForResolved(serviceId, incidentId, signal) {
    return this.poll(async currentSignal => {
      const { incidents, service } = await this.incidentState(serviceId, currentSignal);
      const incident = incidents.find(candidate => candidate.id === incidentId);
      requireContract(incident, 'Original incident disappeared before recovery');
      return service.status === 'UP' && incident.resolvedAt !== null ? incident : null;
    }, signal);
  }

  isOwned(service) {
    const match = typeof service?.name === 'string' && service.name.match(ownedName);
    return Boolean(match && service.url === `${this.config.targetBaseUrl}/target/${match[1]}` &&
      Number.isSafeInteger(service.id) && service.id > 0);
  }

  async cleanupOrphans() {
    try {
      const services = validateServices(await this.api.request('GET', '/api/services'));
      for (const service of services.filter(candidate => this.isOwned(candidate))) {
        await this.api.request('DELETE', `/api/services/${service.id}`, { expectedStatus: 204 });
        this.log('orphan_deleted', { service_id: service.id });
      }
    } catch (error) {
      this.metrics.cleanupErrors++;
      this.log('cleanup_failed', { message: error.message });
    }
  }

  async runCycle() {
    await this.cleanupOrphans();
    if (this.shutdownSignal?.aborted) return false;
    const token = randomUUID();
    const settings = {
      name: `sli-prober-${token}`,
      url: `${this.config.targetBaseUrl}/target/${token}`,
      expectedStatusCode: 200,
      checkIntervalSeconds: this.config.serviceCheckIntervalSeconds,
      timeoutMs: this.config.serviceTimeoutMs,
      maxResponseTimeMs: this.config.serviceMaxResponseTimeMs,
    };
    let serviceId;
    let success = true;
    try {
      const created = await this.scenario('create', this.config.crudDeadlineMs, async signal => {
        const value = this.validateService(await this.api.request('POST', '/api/services', {
          body: settings, expectedStatus: 201, signal,
        }), settings);
        serviceId = value.id;
        this.validateService(await this.api.request('GET', `/api/services/${serviceId}`, { signal }), settings, serviceId);
        return value;
      });
      success &&= created.ok;
      if (created.ok) {
        const updatedSettings = { ...settings, name: `${settings.name}-updated` };
        const updated = await this.scenario('update', this.config.crudDeadlineMs, async signal => {
          this.validateService(await this.api.request('PUT', `/api/services/${serviceId}`, {
            body: updatedSettings, signal,
          }), updatedSettings, serviceId);
          this.validateService(await this.api.request('GET', `/api/services/${serviceId}`, { signal }), updatedSettings, serviceId);
        });
        success &&= updated.ok;
        if (updated.ok) {
          const opened = await this.scenario('incident_open', this.config.openDeadlineMs, async signal => {
            this.target.fail(token);
            return this.waitForOpen(serviceId, signal);
          });
          success &&= opened.ok;
          let incident = opened.value;
          if (!incident && opened.outcome === 'timeout' && !this.shutdownSignal?.aborted) {
            try {
              incident = await this.waitForOpen(serviceId, this.deadline(this.config.settleTimeoutMs));
              this.log('late_incident_observed', { service_id: serviceId, incident_id: incident.id });
            } catch (error) {
              this.log('incident_not_observed', { service_id: serviceId, message: error.message });
            }
          }
          if (incident) {
            const resolved = await this.scenario('incident_resolve', this.config.resolveDeadlineMs, async signal => {
              this.target.recover(token);
              return this.waitForResolved(serviceId, incident.id, signal);
            });
            success &&= resolved.ok;
            if (!resolved.ok && resolved.outcome === 'timeout' && !this.shutdownSignal?.aborted) {
              try {
                await this.waitForResolved(serviceId, incident.id, this.deadline(this.config.settleTimeoutMs));
                this.log('late_recovery_observed', { service_id: serviceId, incident_id: incident.id });
              } catch (error) {
                this.log('recovery_not_observed', { service_id: serviceId, message: error.message });
              }
            }
          } else {
            this.metrics.skip('incident_resolve');
          }
        } else {
          this.metrics.skip('incident_open');
          this.metrics.skip('incident_resolve');
        }
      } else {
        for (const name of ['update', 'incident_open', 'incident_resolve']) this.metrics.skip(name);
      }
    } finally {
      this.target.recover(token);
      if (serviceId) {
        const deleted = await this.scenario('delete', this.config.crudDeadlineMs, async signal => {
          await this.api.request('DELETE', `/api/services/${serviceId}`, { expectedStatus: 204, signal });
          const missing = await this.api.request('GET', `/api/services/${serviceId}`, { expectedStatus: 404, signal });
          requireContract(missing?.code === 'SERVICE_NOT_FOUND', 'Deletion was not confirmed by the API');
        });
        success &&= deleted.ok;
      } else {
        this.metrics.skip('delete');
      }
      this.metrics.cycleFinished = Date.now() / 1000;
    }
    return success;
  }

  async checkApi() {
    try {
      const [services, incidents] = await Promise.all([
        this.api.request('GET', '/api/services'),
        this.api.request('GET', '/api/incidents'),
      ]);
      validateServices(services);
      validateIncidents(incidents);
      this.metrics.recordApi('on_time');
    } catch (error) {
      this.metrics.recordApi(error.outcome ?? 'error');
      this.log('api_check_failed', { outcome: error.outcome ?? 'error', message: error.message });
    }
  }
}
