import { incidents } from '../api/incidents.js'
import { element, heading } from '../components/dom.js'
import { incidentsTable } from '../components/incidents-table.js'

export async function incidentsList({ signal }) {
  const items = await incidents.list(signal)
  if (signal.aborted) return
  document.title = 'Incidents — Service Monitor'
  return element('div', {}, heading('Incidents'), incidentsTable(items, { showService: true }))
}
