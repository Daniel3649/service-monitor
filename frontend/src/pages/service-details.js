import { services } from '../api/services.js'
import { element, heading, link, serviceUrl, statusBadge, timestamp, table, emptyState } from '../components/dom.js'
import { incidentsTable } from '../components/incidents-table.js'

function detailSection(title, rows) {
  return element('section', { class: 'details-section' }, element('h2', {}, title),
    element('dl', {}, rows.map(([label, value]) => element('div', { class: 'detail-row' },
      element('dt', {}, label), element('dd', {}, value),
    ))),
  )
}

export async function serviceDetails(id, { navigate, signal }) {
  const [service, checks, incidents] = await Promise.all([
    services.get(id, signal), services.checks(id, signal), services.incidents(id, signal),
  ])
  if (signal.aborted) return
  document.title = `${service.name} — Service Monitor`
  const deleteButton = element('button', { class: 'button button-danger', type: 'button' }, 'Delete service')
  const deleteError = element('p', { class: 'form-errors', role: 'alert', hidden: true })
  deleteButton.addEventListener('click', async () => {
    if (deleteButton.disabled || signal.aborted) return
    if (!window.confirm('Delete this service and its entire check and incident history?')) return
    deleteButton.disabled = true
    deleteButton.textContent = 'Deleting…'
    deleteError.hidden = true
    try {
      await services.remove(id, signal)
      if (!signal.aborted) navigate('/service')
    } catch (error) {
      if (!signal.aborted) {
        deleteError.textContent = error.message
        deleteError.hidden = false
      }
    } finally {
      deleteButton.disabled = false
      deleteButton.textContent = 'Delete service'
    }
  })
  return element('div', {},
    link('/service', '← Back to services', 'back-link'),
    heading(service.name, element('div', { class: 'actions' }, link(`${serviceUrl(id)}/edit`, 'Edit', 'button'), deleteButton)),
    deleteError,
    element('div', { class: 'details-grid' },
      detailSection('Settings', [
        ['URL', service.url], ['Expected status code', service.expectedStatusCode],
        ['Check interval (seconds)', service.checkIntervalSeconds], ['Timeout (ms)', service.timeoutMs],
        ['Maximum response time (ms)', service.maxResponseTimeMs],
      ]),
      detailSection('Current state', [
        ['Status', statusBadge(service.status)], ['Last check', timestamp(service.lastCheckedAt, 'Not checked yet')],
        ['Next check', timestamp(service.nextCheckAt)], ['Consecutive failures', service.consecutiveFailures],
        ['Consecutive successes', service.consecutiveSuccesses], ['Created', timestamp(service.createdAt)],
        ['Updated', timestamp(service.updatedAt)],
      ]),
    ),
    element('section', { class: 'history-section' }, element('h2', {}, 'Latest checks'),
      checks.length ? table('Latest checks', [
        { title: 'Checked', className: 'timestamp', render: (check) => timestamp(check.checkedAt) },
        { title: 'HTTP status', render: (check) => check.httpStatusCode ?? '—' },
        { title: 'Response time (ms)', render: (check) => check.responseTimeMs ?? '—' },
        { title: 'Result', render: (check) => statusBadge(check.result) },
        { title: 'Error', className: 'error-message', render: (check) => check.errorMessage ?? '—' },
      ], checks) : emptyState('No checks yet.'),
    ),
    element('section', { class: 'history-section' }, element('h2', {}, 'Incidents'), incidentsTable(incidents)),
  )
}
