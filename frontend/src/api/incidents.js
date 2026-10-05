import { request } from './client.js'
export const incidents = { list: (signal) => request('/incidents', { signal }) }
