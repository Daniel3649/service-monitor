import { element, link } from '../components/dom.js'

export function errorPage(error = {}) {
  const notFound = error.status === 404
  const title = notFound ? 'Page not found' : 'Something went wrong'
  document.title = `${title} — Service Monitor`
  return element('section', { class: 'problem-page' },
    element('p', { class: 'problem-status' }, error.status || 'Connection error'),
    element('h1', {}, title),
    element('p', { class: 'problem-description', role: 'alert' }, error.message || 'We could not complete your request. Please try again later.'),
    link('/service', 'Back to services', 'button button-primary'),
  )
}
