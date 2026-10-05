import test from 'node:test'
import assert from 'node:assert/strict'
import { matchRoute } from '../../src/router.js'

test('root, old links and trailing slashes resolve to the matching page', () => {
  assert.deepEqual(matchRoute('/'), { type: 'services' })
  assert.deepEqual(matchRoute('/service/'), { type: 'services' })
  assert.deepEqual(matchRoute('/service/new'), { type: 'service-create' })
  assert.deepEqual(matchRoute('/service/7'), { type: 'service-details', id: '7' })
  assert.deepEqual(matchRoute('/service/7/edit/'), { type: 'service-edit', id: '7' })
  assert.deepEqual(matchRoute('/incident'), { type: 'incidents' })
})

test('IDs stay strings so routing does not round a backend Long', () => {
  assert.deepEqual(matchRoute('/service/9223372036854775807'), { type: 'service-details', id: '9223372036854775807' })
})

test('unknown paths and malformed IDs show the error page', () => {
  for (const path of ['/unknown', '/service/-1', '/service/0', '/service/abc', '/service/7/other', '/incident/7']) {
    assert.deepEqual(matchRoute(path), { type: 'error' }, path)
  }
})
