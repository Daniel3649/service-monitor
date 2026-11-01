import { test, expect } from '@playwright/test'

const baseService = {
  id: 7, name: 'API', url: 'https://example.com/health', status: 'DOWN',
  expectedStatusCode: 200, checkIntervalSeconds: 30, timeoutMs: 5000, maxResponseTimeMs: 1000,
  consecutiveFailures: 3, consecutiveSuccesses: 0, lastCheckedAt: null,
  nextCheckAt: '2026-01-02T00:00:30Z', createdAt: '2026-01-01T00:00:00Z', updatedAt: '2026-01-02T00:00:00Z',
}

async function mockApi(page, { items = [baseService], checks = [], incidents = [] } = {}) {
  const state = { items: structuredClone(items), writes: [] }
  await page.route((url) => url.pathname.startsWith('/api/'), async (route) => {
    const request = route.request()
    const path = new URL(request.url()).pathname
    const method = request.method()
    const servicePath = path.match(/^\/api\/services\/(\d+)$/)
    if (path === '/api/services' && method === 'GET') return route.fulfill({ json: state.items })
    if (path === '/api/services' && method === 'POST') {
      const body = request.postDataJSON()
      state.writes.push({ method, body })
      const service = { ...baseService, ...body, id: 8, status: 'UNKNOWN' }
      state.items.push(service)
      return route.fulfill({ status: 201, json: service })
    }
    if (servicePath) {
      const id = Number(servicePath[1])
      const index = state.items.findIndex((service) => service.id === id)
      if (index === -1) return route.fulfill({ status: 404, json: { code: 'SERVICE_NOT_FOUND', message: 'Service was not found.', fieldErrors: {} } })
      if (method === 'GET') return route.fulfill({ json: state.items[index] })
      if (method === 'PUT') {
        const body = request.postDataJSON()
        state.writes.push({ method, body })
        state.items[index] = { ...state.items[index], ...body }
        return route.fulfill({ json: state.items[index] })
      }
      if (method === 'DELETE') {
        state.items.splice(index, 1)
        return route.fulfill({ status: 204, body: '' })
      }
    }
    if (/\/checks$/.test(path)) return route.fulfill({ json: checks })
    if (path === '/api/incidents' || /\/incidents$/.test(path)) return route.fulfill({ json: incidents })
    return route.fulfill({ status: 404, json: { message: 'Not found' } })
  })
  return state
}

test('root lists services and history navigation works without reloading the document', async ({ page }) => {
  await mockApi(page)
  await page.goto('/')
  await expect(page.getByRole('heading', { name: 'Monitored Services' })).toBeVisible()
  await page.evaluate(() => { window.documentMarker = 'same document' })
  await page.getByRole('link', { name: 'API', exact: true }).click()
  await expect(page).toHaveURL(/\/service\/7$/)
  await expect(page.getByRole('heading', { name: 'API', exact: true })).toBeVisible()
  await page.getByRole('link', { name: 'Incidents', exact: true }).click()
  await expect(page.getByRole('heading', { name: 'Incidents', exact: true })).toBeVisible()
  await page.goBack()
  await expect(page.getByRole('heading', { name: 'API', exact: true })).toBeVisible()
  await page.goBack()
  await expect(page.getByRole('heading', { name: 'Monitored Services' })).toBeVisible()
  await page.goForward()
  await expect(page.getByRole('heading', { name: 'API', exact: true })).toBeVisible()
  expect(await page.evaluate(() => window.documentMarker)).toBe('same document')
})

test('create, edit and delete use JSON API and preserve settings', async ({ page }) => {
  const state = await mockApi(page, { items: [] })
  await page.goto('/service')
  await expect(page.getByText('No services yet. Add a service to start monitoring.')).toBeVisible()
  await page.getByRole('link', { name: 'Add service' }).click()
  await expect(page.getByLabel('Check interval (seconds)', { exact: true })).toHaveValue('5')
  await expect(page.getByLabel('Timeout (ms)', { exact: true })).toHaveValue('5000')
  await page.getByLabel('Name', { exact: true }).fill(' API v2 ')
  await page.getByLabel('URL', { exact: true }).fill('https://example.org/health')
  await page.getByRole('button', { name: 'Create', exact: true }).click()
  await expect(page).toHaveURL(/\/service\/8$/)
  await expect(page.getByRole('heading', { name: 'API v2', exact: true })).toBeVisible()
  await expect(page.getByText('No checks yet.')).toBeVisible()
  await expect(page.getByText('No incidents yet.')).toBeVisible()
  expect(state.writes[0].body).toEqual({ name: 'API v2', url: 'https://example.org/health', expectedStatusCode: 200, checkIntervalSeconds: 5, timeoutMs: 5000, maxResponseTimeMs: 1000 })
  await page.getByRole('link', { name: 'Edit', exact: true }).click()
  await expect(page.getByLabel('Name', { exact: true })).toHaveValue('API v2')
  await page.getByLabel('Name', { exact: true }).fill('API v3')
  await page.getByLabel('Timeout (ms)', { exact: true }).fill('3000')
  await page.getByRole('button', { name: 'Save', exact: true }).click()
  await expect(page.getByRole('heading', { name: 'API v3', exact: true })).toBeVisible()
  expect(state.writes[1].method).toBe('PUT')
  expect(state.writes[1].body.timeoutMs).toBe(3000)
  page.once('dialog', (dialog) => dialog.accept())
  await page.getByRole('button', { name: 'Delete service' }).click()
  await expect(page).toHaveURL(/\/service$/)
  await expect(page.getByText('No services yet. Add a service to start monitoring.')).toBeVisible()
})

for (const status of [400, 409]) {
  test(`${status} form errors are associated with fields and keep entered values`, async ({ page }) => {
    await mockApi(page)
    await page.route('**/api/services', (route) => route.fulfill({ status, json: {
      code: status === 409 ? 'DUPLICATE_SERVICE' : 'VALIDATION_ERROR', message: 'Correct the fields.',
      fieldErrors: { name: ['Choose another name.'], maxResponseTimeMs: ['Must be less than timeout.'], _global: ['Please retry.'] },
    } }))
    await page.goto('/service/new')
    await page.getByLabel('Name', { exact: true }).fill('Taken name')
    await page.getByLabel('URL', { exact: true }).fill('https://example.com')
    await page.getByRole('button', { name: 'Create', exact: true }).click()
    await expect(page.getByLabel('Name', { exact: true })).toHaveAttribute('aria-invalid', 'true')
    await expect(page.getByLabel('Name', { exact: true })).toBeFocused()
    await expect(page.locator('#name-errors')).toHaveText('Choose another name.')
    await expect(page.locator('#maxResponseTimeMs-errors')).toHaveText('Must be less than timeout.')
    await expect(page.getByRole('alert')).toContainText('Please retry.')
    await expect(page.getByLabel('Name', { exact: true })).toHaveValue('Taken name')
    await expect(page.getByRole('button', { name: 'Create', exact: true })).toBeEnabled()
  })
}

test('direct details, histories and incident links render safely', async ({ page }) => {
  const unsafe = '<img src=x onerror="window.injected=true">'
  await mockApi(page, {
    items: [{ ...baseService, name: unsafe, url: unsafe }],
    checks: [{ id: 1, checkedAt: '2026-01-02T00:00:00Z', httpStatusCode: null, responseTimeMs: 0, result: 'FAILURE', errorMessage: unsafe }],
    incidents: [{ id: 2, serviceId: 7, serviceName: unsafe, startedAt: '2026-01-02T00:00:00Z', resolvedAt: null, isOpen: true }],
  })
  await page.goto('/service/7')
  await expect(page.getByRole('heading', { name: unsafe, exact: true })).toBeVisible()
  await expect(page.getByRole('table', { name: 'Latest checks', exact: true })).toContainText(unsafe)
  await expect(page.getByRole('table', { name: 'Service incidents' })).toContainText('OPEN')
  await expect(page.locator('main img')).toHaveCount(0)
  await page.reload()
  await expect(page.getByRole('heading', { name: unsafe, exact: true })).toBeVisible()
  await page.getByRole('link', { name: 'Incidents', exact: true }).click()
  await expect(page.getByRole('link', { name: unsafe, exact: true })).toHaveAttribute('href', '/service/7')
  expect(await page.evaluate(() => window.injected)).toBeUndefined()
})

test('unknown routes and API 404 show an error page', async ({ page }) => {
  await mockApi(page)
  await page.goto('/unknown')
  await expect(page.getByRole('heading', { name: 'Page not found' })).toBeVisible()
  await page.goto('/service/999')
  await expect(page.getByRole('heading', { name: 'Page not found' })).toBeVisible()
  await expect(page.getByRole('alert')).toHaveText('Service was not found.')
})

test('loading and late responses cannot replace a newly selected page', async ({ page }) => {
  await mockApi(page)
  let release
  const gate = new Promise((resolve) => { release = resolve })
  await page.route('**/api/services', async (route) => {
    await gate
    await route.fulfill({ json: [baseService] }).catch(() => {})
  })
  await page.goto('/service')
  await expect(page.getByRole('status')).toHaveText('Loading…')
  await page.getByRole('link', { name: 'Incidents', exact: true }).click()
  await expect(page.getByRole('heading', { name: 'Incidents', exact: true })).toBeVisible()
  release()
  await expect(page.getByRole('heading', { name: 'Incidents', exact: true })).toBeVisible()
  await expect(page).toHaveTitle('Incidents — Service Monitor')
})

test('submitting disables the form and ignores repeated submit events', async ({ page }) => {
  const state = await mockApi(page)
  let release
  const gate = new Promise((resolve) => { release = resolve })
  let requests = 0
  await page.route('**/api/services', async (route) => {
    requests++
    await gate
    await route.fulfill({ status: 201, json: { ...baseService, name: 'New' } })
  })
  await page.goto('/service/new')
  await page.getByLabel('Name', { exact: true }).fill('New')
  await page.getByLabel('URL', { exact: true }).fill('https://example.com')
  await page.getByRole('button', { name: 'Create', exact: true }).click()
  await expect(page.getByRole('button', { name: 'Saving…' })).toBeDisabled()
  await expect(page.getByLabel('Name', { exact: true })).toBeDisabled()
  await page.locator('form').evaluate((form) => form.dispatchEvent(new Event('submit', { bubbles: true, cancelable: true })))
  expect(requests).toBe(1)
  release()
  await expect(page).toHaveURL(/\/service\/7$/)
  expect(state.items).toHaveLength(1)
})

test('API messages and field errors are displayed as text', async ({ page }) => {
  const unsafe = '<script>window.injected=true</script>'
  await page.route('**/api/services', (route) => route.fulfill({ status: 400, json: { message: unsafe, fieldErrors: { name: [unsafe] } } }))
  await page.goto('/service/new')
  await page.getByLabel('Name', { exact: true }).fill('New')
  await page.getByLabel('URL', { exact: true }).fill('https://example.com')
  await page.getByRole('button', { name: 'Create', exact: true }).click()
  await expect(page.getByRole('alert')).toHaveText(unsafe)
  await expect(page.locator('#name-errors')).toHaveText(unsafe)
  await expect(page.locator('main script')).toHaveCount(0)
  expect(await page.evaluate(() => window.injected)).toBeUndefined()
})

test('a server failure keeps the form editable and preserves its values', async ({ page }) => {
  await page.route('**/api/services', (route) => route.fulfill({ status: 500, json: { message: 'Please try again later.', fieldErrors: {} } }))
  await page.goto('/service/new')
  await page.getByLabel('Name', { exact: true }).fill('New')
  await page.getByLabel('URL', { exact: true }).fill('https://example.com')
  await page.getByRole('button', { name: 'Create', exact: true }).click()
  await expect(page.getByRole('alert')).toHaveText('Please try again later.')
  await expect(page.getByLabel('Name', { exact: true })).toHaveValue('New')
  await expect(page.getByRole('button', { name: 'Create', exact: true })).toBeEnabled()
})

test('cancelled deletion sends no request and failed deletion keeps the details', async ({ page }) => {
  await mockApi(page)
  let deletes = 0
  await page.route('**/api/services/7', async (route) => {
    if (route.request().method() !== 'DELETE') return route.fallback()
    deletes++
    return route.fulfill({ status: 500, json: { message: 'Could not delete the service.' } })
  })
  await page.goto('/service/7')
  await expect(page.getByRole('heading', { name: 'API', exact: true })).toBeVisible()
  page.once('dialog', (dialog) => dialog.dismiss())
  await page.getByRole('button', { name: 'Delete service' }).click()
  expect(deletes).toBe(0)
  page.once('dialog', (dialog) => dialog.accept())
  await page.getByRole('button', { name: 'Delete service' }).click()
  await expect(page.getByRole('alert')).toHaveText('Could not delete the service.')
  await expect(page).toHaveURL(/\/service\/7$/)
  await expect(page.getByRole('button', { name: 'Delete service' })).toBeEnabled()
})
