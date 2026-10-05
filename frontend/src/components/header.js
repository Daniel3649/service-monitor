import { element, link } from './dom.js'

export function createHeader() {
  const services = link('/service', 'Services')
  const incidents = link('/incident', 'Incidents')
  const node = element('header', { class: 'site-header' }, element('div', { class: 'header-inner' },
    link('/service', 'Service Monitor', 'brand'),
    element('nav', { class: 'site-nav', 'aria-label': 'Main navigation' }, services, incidents),
  ))
  return {
    node,
    setActive(route) {
      for (const [anchor, active] of [[services, route.type.startsWith('service')], [incidents, route.type === 'incidents']]) {
        if (active) anchor.setAttribute('aria-current', 'page')
        else anchor.removeAttribute('aria-current')
      }
    },
  }
}
