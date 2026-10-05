import { element, link } from './dom.js'

const fields = [
  { name: 'name', label: 'Name', type: 'text', defaultValue: '', maxlength: 100, wide: true },
  { name: 'url', label: 'URL', type: 'url', defaultValue: '', maxlength: 2048, wide: true, placeholder: 'https://example.com/health' },
  { name: 'expectedStatusCode', label: 'Expected status code', type: 'number', defaultValue: 200, min: 100, max: 599 },
  { name: 'checkIntervalSeconds', label: 'Check interval (seconds)', type: 'number', defaultValue: 30, min: 5 },
  { name: 'timeoutMs', label: 'Timeout (ms)', type: 'number', defaultValue: 5000, min: 1 },
  { name: 'maxResponseTimeMs', label: 'Maximum response time (ms)', type: 'number', defaultValue: 1000, min: 1 },
]

export function serviceForm({ values = {}, submitLabel, cancelUrl, onSubmit, onSuccess, signal }) {
  const inputs = new Map()
  const errors = new Map()
  const summary = element('div', { class: 'form-errors', role: 'alert', hidden: true, tabindex: '-1' })
  const submit = element('button', { class: 'button button-primary', type: 'submit' }, submitLabel)
  const form = element('form', { class: 'service-form' }, summary,
    element('div', { class: 'form-fields' }, fields.map((field) => {
      const errorId = `${field.name}-errors`
      const hintId = field.name === 'maxResponseTimeMs' ? 'response-time-hint' : null
      const input = element('input', {
        id: field.name, name: field.name, type: field.type, required: true,
        maxlength: field.maxlength, min: field.min, max: field.max, step: field.type === 'number' ? 1 : null,
        placeholder: field.placeholder, 'aria-describedby': [errorId, hintId].filter(Boolean).join(' '),
      })
      input.value = values[field.name] ?? field.defaultValue
      const error = element('p', { id: errorId, class: 'field-error', hidden: true })
      inputs.set(field.name, input)
      errors.set(field.name, error)
      input.addEventListener('input', () => {
        input.classList.remove('is-invalid')
        input.removeAttribute('aria-invalid')
        error.hidden = true
      })
      return element('div', { class: field.wide ? 'field field-wide' : 'field' },
        element('label', { for: field.name }, field.label), input, error,
        hintId ? element('p', { id: hintId, class: 'field-hint' }, 'Maximum response time must be less than timeout.') : null,
      )
    })),
    element('div', { class: 'actions form-actions' }, submit, link(cancelUrl, 'Cancel')),
  )

  function showErrors(error) {
    summary.replaceChildren(element('p', {}, error.message))
    const global = []
    for (const [field, messages] of Object.entries(error.fieldErrors ?? {})) {
      const input = inputs.get(field)
      if (!input) { global.push(...messages); continue }
      input.classList.add('is-invalid')
      input.setAttribute('aria-invalid', 'true')
      const target = errors.get(field)
      target.textContent = messages.join(' ')
      target.hidden = false
    }
    if (global.length) summary.append(element('ul', {}, global.map((message) => element('li', {}, message))))
    summary.hidden = false
  }

  let pending = false
  form.addEventListener('submit', async (event) => {
    event.preventDefault()
    if (pending || signal?.aborted) return
    summary.hidden = true
    for (const [name, input] of inputs) {
      input.classList.remove('is-invalid')
      input.removeAttribute('aria-invalid')
      errors.get(name).hidden = true
    }
    const body = Object.fromEntries(fields.map(({ name, type }) => {
      const value = inputs.get(name).value
      return [name, type === 'number' ? Number(value) : value.trim()]
    }))
    pending = true
    form.setAttribute('aria-busy', 'true')
    submit.textContent = 'Saving…'
    submit.disabled = true
    for (const input of inputs.values()) input.disabled = true
    try {
      const saved = await onSubmit(body, signal)
      if (!signal?.aborted) onSuccess(saved)
    } catch (error) {
      if (!signal?.aborted) showErrors(error)
    } finally {
      pending = false
      form.removeAttribute('aria-busy')
      submit.textContent = submitLabel
      submit.disabled = false
      for (const input of inputs.values()) input.disabled = false
      if (!summary.hidden && !signal?.aborted) {
        const invalid = [...inputs.values()].find((input) => input.getAttribute('aria-invalid') === 'true')
        const focusTarget = invalid ?? summary
        focusTarget.focus()
      }
    }
  })
  return form
}
