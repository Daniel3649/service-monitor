import { services } from '../api/services.js'
import { element, heading, link, serviceUrl, statusBadge, timestamp, table, emptyState } from '../components/dom.js'

export async function servicesList({ signal }) {
  const items = await services.list(signal)
  if (signal.aborted) return
  document.title = 'Service Monitor'
  return element('div', {},
    heading('Monitored Services', link('/service/new', 'Add service', 'button button-primary')),
    items.length ? table('Monitored services', [
      { title: 'Name', className: 'service-name', render: (service) => link(serviceUrl(service.id), service.name) },
      { title: 'URL', className: 'url', render: (service) => service.url },
      { title: 'Status', render: (service) => statusBadge(service.status) },
      { title: 'Last check', className: 'timestamp', render: (service) => timestamp(service.lastCheckedAt, 'Not checked yet') },
      { title: 'Actions', className: 'row-action', render: (service) => link(`${serviceUrl(service.id)}/edit`, 'Edit') },
    ], items) : emptyState('No services yet. Add a service to start monitoring.'),
  )
}
