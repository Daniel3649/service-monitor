export class ApiError extends Error {
  constructor(message, { status = 0, code = 'HTTP_ERROR', fieldErrors = {}, cause } = {}) {
    super(message, { cause })
    this.name = 'ApiError'
    this.status = status
    this.code = code
    this.fieldErrors = Object.fromEntries(
      Object.entries(fieldErrors && typeof fieldErrors === 'object' ? fieldErrors : {})
        .filter(([, messages]) => Array.isArray(messages))
        .map(([field, messages]) => [field, messages.filter((message) => typeof message === 'string')]),
    )
  }
}

export async function request(path, { method = 'GET', body, signal } = {}) {
  let response
  try {
    response = await fetch(`/api${path}`, {
      method, signal,
      headers: { Accept: 'application/json', ...(body !== undefined ? { 'Content-Type': 'application/json' } : {}) },
      ...(body !== undefined ? { body: JSON.stringify(body) } : {}),
    })
  } catch (cause) {
    if (signal?.aborted || cause.name === 'AbortError') throw cause
    throw new ApiError('Cannot connect to the server. Please try again.', { code: 'NETWORK_ERROR', cause })
  }
  if (response.status === 204 && response.ok) return null

  let payload
  try {
    payload = await response.json()
  } catch (cause) {
    if (signal?.aborted || cause.name === 'AbortError') throw cause
    if (response.ok) {
      throw new ApiError('The server returned an invalid response. Please try again.', {
        status: response.status, code: 'INVALID_RESPONSE', cause,
      })
    }
  }
  if (!response.ok) {
    throw new ApiError(
      typeof payload?.message === 'string' ? payload.message : 'We could not complete your request. Please try again later.',
      {
        status: response.status,
        code: typeof payload?.code === 'string' ? payload.code : 'HTTP_ERROR',
        fieldErrors: payload?.fieldErrors,
      },
    )
  }
  return payload
}
