import { services } from '../api/services.js'
import { element, heading, link, serviceUrl } from '../components/dom.js'
import { serviceForm } from '../components/service-form.js'

export function serviceCreate({ navigate, signal }) {
  document.title = 'Add service — Service Monitor'
  return element('div', {}, link('/service', '← Back to services', 'back-link'), heading('Add service'),
    serviceForm({
      submitLabel: 'Create', cancelUrl: '/service', signal,
      onSubmit: services.create,
      onSuccess: (saved) => navigate(serviceUrl(saved.id)),
    }),
  )
}
