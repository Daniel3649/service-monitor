import test from 'node:test'
import assert from 'node:assert/strict'
import { ApiError, request } from '../../src/api/client.js'

test('GET uses a relative API URL and passes cancellation to fetch', async (t) => {
  const signal = new AbortController().signal
  t.mock.method(globalThis, 'fetch', async (url, options) => {
    assert.equal(url, '/api/services')
    assert.equal(options.method, 'GET')
    assert.equal(options.headers.Accept, 'application/json')
    assert.equal(options.signal, signal)
    assert.equal(options.body, undefined)
    return Response.json([{ id: 7 }])
  })
  assert.deepEqual(await request('/services', { signal }), [{ id: 7 }])
})

test('writes serialize numeric settings as JSON and return the response', async (t) => {
  const body = { name: 'API', url: 'https://example.com', timeoutMs: 5000 }
  t.mock.method(globalThis, 'fetch', async (url, options) => {
    assert.equal(options.method, 'POST')
    assert.equal(options.headers['Content-Type'], 'application/json')
    assert.deepEqual(JSON.parse(options.body), body)
    return Response.json({ id: 7, ...body }, { status: 201 })
  })
  assert.equal((await request('/services', { method: 'POST', body })).id, 7)
})

test('DELETE handles 204 without attempting to parse a body', async (t) => {
  t.mock.method(globalThis, 'fetch', async () => ({
    ok: true, status: 204, json: () => assert.fail('204 has no JSON body'),
  }))
  assert.equal(await request('/services/7', { method: 'DELETE' }), null)
})

for (const status of [400, 404, 409, 500]) {
  test(`HTTP ${status} preserves the structured error and trusts the HTTP status`, async (t) => {
    t.mock.method(globalThis, 'fetch', async () => Response.json({
      status: 200, code: 'VALIDATION_ERROR', message: 'Correct the fields.', fieldErrors: { url: ['Invalid URL'] },
    }, { status }))
    await assert.rejects(request('/services'), (error) => {
      assert.ok(error instanceof ApiError)
      assert.equal(error.status, status)
      assert.equal(error.code, 'VALIDATION_ERROR')
      assert.equal(error.message, 'Correct the fields.')
      assert.deepEqual(error.fieldErrors, { url: ['Invalid URL'] })
      return true
    })
  })
}

test('an HTML proxy error produces a generic message without echoing the response', async (t) => {
  t.mock.method(globalThis, 'fetch', async () => new Response('<h1>Internal proxy details</h1>', { status: 502 }))
  await assert.rejects(request('/services'), (error) => error.status === 502 && !error.message.includes('Internal proxy details'))
})

test('invalid successful JSON is reported as an invalid response', async (t) => {
  t.mock.method(globalThis, 'fetch', async () => new Response('<html>Not an API</html>'))
  await assert.rejects(request('/services'), (error) => error.code === 'INVALID_RESPONSE')
})

test('network failures keep their cause and have a useful message', async (t) => {
  const cause = new TypeError('Failed to fetch')
  t.mock.method(globalThis, 'fetch', async () => { throw cause })
  await assert.rejects(request('/services'), (error) => error.code === 'NETWORK_ERROR' && error.cause === cause)
})

test('aborted requests remain cancellations', async (t) => {
  const cause = new DOMException('Aborted', 'AbortError')
  t.mock.method(globalThis, 'fetch', async () => { throw cause })
  await assert.rejects(request('/services'), (error) => error === cause)
})

test('malformed field errors are filtered before they reach the DOM', () => {
  const error = new ApiError('Invalid', { fieldErrors: { name: ['Duplicate', null, 42], url: 'not an array', _global: ['Retry'] } })
  assert.deepEqual(error.fieldErrors, { name: ['Duplicate'], _global: ['Retry'] })
})
