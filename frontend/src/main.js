import './styles/app.css'
import { ApiError } from './api/client.js'
import { element } from './components/dom.js'
import { createHeader } from './components/header.js'
import { createRouter } from './router.js'
import { servicesList } from './pages/services-list.js'
import { serviceDetails } from './pages/service-details.js'
import { serviceCreate } from './pages/service-create.js'
import { serviceEdit } from './pages/service-edit.js'
import { incidentsList } from './pages/incidents-list.js'
import { errorPage } from './pages/error.js'

const header = createHeader()
const outlet = element('main', { id: 'main-content' })
document.querySelector('#app').replaceChildren(header.node, outlet)

const router = createRouter({
  outlet,
  onRoute: header.setActive,
  renderPage(route, context) {
    switch (route.type) {
      case 'services': return servicesList(context)
      case 'service-details': return serviceDetails(route.id, context)
      case 'service-create': return serviceCreate(context)
      case 'service-edit': return serviceEdit(route.id, context)
      case 'incidents': return incidentsList(context)
      default: return errorPage(new ApiError('The page you requested could not be found.', { status: 404 }))
    }
  },
})
router.start()
if (import.meta.hot) import.meta.hot.dispose(() => router.dispose())
