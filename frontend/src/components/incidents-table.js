import { link, serviceUrl, statusBadge, timestamp, table, emptyState } from './dom.js'

export function incidentsTable(items, { showService = false } = {}) {
  if (!items.length) return emptyState('No incidents yet.')
  return table(showService ? 'Incidents' : 'Service incidents', [
    ...(showService ? [{ title: 'Service', className: 'service-name', render: (incident) => link(serviceUrl(incident.serviceId), incident.serviceName) }] : []),
    { title: 'Started', className: 'timestamp', render: (incident) => timestamp(incident.startedAt) },
    { title: 'Resolved', className: 'timestamp', render: (incident) => timestamp(incident.resolvedAt) },
    { title: 'Status', render: (incident) => statusBadge(incident.isOpen ? 'OPEN' : 'RESOLVED') },
  ], items)
}
