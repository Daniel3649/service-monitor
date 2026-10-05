import { services } from '../api/services.js'
import { element, heading, link, serviceUrl } from '../components/dom.js'
import { serviceForm } from '../components/service-form.js'

export async function serviceEdit(id, { navigate, signal }) {
  const service = await services.get(id, signal)
  if (signal.aborted) return
  document.title = 'Edit service — Service Monitor'
  return element('div', {}, link(serviceUrl(id), '← Back to service', 'back-link'), heading('Edit service'),
    serviceForm({
      values: service, submitLabel: 'Save', cancelUrl: serviceUrl(id), signal,
      onSubmit: (body, signal) => services.update(id, body, signal),
      onSuccess: () => navigate(serviceUrl(id)),
    }),
  )
}
