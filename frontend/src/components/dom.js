export function element(tag, attributes = {}, ...children) {
  const node = document.createElement(tag)
  for (const [name, value] of Object.entries(attributes)) {
    if (value !== undefined && value !== null && value !== false) node.setAttribute(name, value === true ? '' : String(value))
  }
  for (const child of children.flat(Infinity)) {
    if (child !== undefined && child !== null && child !== false) node.append(child instanceof Node ? child : document.createTextNode(String(child)))
  }
  return node
}

export const link = (href, text, className) => element('a', { href, 'data-router-link': true, class: className }, text)
export const serviceUrl = (id) => `/service/${encodeURIComponent(id)}`
export const heading = (title, ...actions) => element('div', { class: 'page-heading' }, element('h1', {}, title), ...actions)
export const emptyState = (message) => element('p', { class: 'empty-state' }, message)
export const loading = () => element('p', { class: 'empty-state', role: 'status' }, 'Loading…')

export function statusBadge(value) {
  const known = ['UNKNOWN', 'UP', 'DOWN', 'DEGRADED', 'SUCCESS', 'FAILURE', 'OPEN', 'RESOLVED']
  const className = known.includes(value) ? value.toLowerCase() : 'unknown'
  return element('span', { class: `status status--${className}` }, value ?? 'UNKNOWN')
}

export function timestamp(value, fallback = '—') {
  if (!value) return fallback
  const date = new Date(value)
  if (Number.isNaN(date.getTime())) return String(value)
  return element('time', { datetime: value, title: value }, date.toLocaleString())
}

export function table(label, columns, rows) {
  return element('div', { class: 'table-wrap' }, element('table', { 'aria-label': label },
    element('thead', {}, element('tr', {}, columns.map(({ title, className }) => element('th', { scope: 'col', class: className }, title)))),
    element('tbody', {}, rows.map((row) => element('tr', {}, columns.map(({ render, className }) => element('td', { class: className }, render(row)))))),
  ))
}
