import { loading } from './components/dom.js'
import { errorPage } from './pages/error.js'

export function matchRoute(pathname) {
  const path = pathname.replace(/\/$/, '') || '/'
  if (path === '/' || path === '/service') return { type: 'services' }
  if (path === '/service/new') return { type: 'service-create' }
  if (path === '/incident') return { type: 'incidents' }
  const service = path.match(/^\/service\/([1-9]\d*)(\/edit)?$/)
  if (service) return { type: service[2] ? 'service-edit' : 'service-details', id: service[1] }
  return { type: 'error' }
}

export function createRouter({ outlet, renderPage, onRoute = () => {} }) {
  let controller
  async function render() {
    controller?.abort()
    const current = new AbortController()
    controller = current
    const route = matchRoute(window.location.pathname)
    onRoute(route)
    outlet.classList.toggle('form-page', ['service-create', 'service-edit', 'error'].includes(route.type))
    outlet.setAttribute('aria-busy', 'true')
    outlet.replaceChildren(loading())
    try {
      const page = await renderPage(route, { navigate, signal: current.signal })
      if (!current.signal.aborted) outlet.replaceChildren(page)
    } catch (error) {
      if (!current.signal.aborted) outlet.replaceChildren(errorPage(error))
    } finally {
      if (!current.signal.aborted) {
        outlet.removeAttribute('aria-busy')
        const heading = outlet.querySelector('h1')
        heading?.setAttribute('tabindex', '-1')
        heading?.focus({ preventScroll: true })
      }
    }
  }
  function navigate(href, { replace = false } = {}) {
    const url = new URL(href, window.location.href)
    if (url.origin !== window.location.origin) return
    if (url.href !== window.location.href) {
      window.history[replace ? 'replaceState' : 'pushState']({}, '', `${url.pathname}${url.search}${url.hash}`)
    }
    window.scrollTo(0, 0)
    return render()
  }
  function handleClick(event) {
    if (event.defaultPrevented || event.button !== 0 || event.metaKey || event.ctrlKey || event.shiftKey || event.altKey) return
    const anchor = event.target.closest?.('a[data-router-link]')
    if (!anchor || anchor.hasAttribute('download') || (anchor.target && anchor.target !== '_self')) return
    if (new URL(anchor.href).origin !== window.location.origin) return
    event.preventDefault()
    navigate(anchor.href)
  }
  document.addEventListener('click', handleClick)
  window.addEventListener('popstate', render)
  return {
    start: render, navigate,
    dispose() {
      controller?.abort()
      document.removeEventListener('click', handleClick)
      window.removeEventListener('popstate', render)
    },
  }
}
