import { request } from './client.js'

const path = (id) => `/services/${encodeURIComponent(id)}`
export const services = {
  list: (signal) => request('/services', { signal }),
  get: (id, signal) => request(path(id), { signal }),
  create: (body, signal) => request('/services', { method: 'POST', body, signal }),
  update: (id, body, signal) => request(path(id), { method: 'PUT', body, signal }),
  remove: (id, signal) => request(path(id), { method: 'DELETE', signal }),
  checks: (id, signal) => request(`${path(id)}/checks`, { signal }),
  incidents: (id, signal) => request(`${path(id)}/incidents`, { signal }),
}
