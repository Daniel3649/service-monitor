import { fileURLToPath } from 'node:url'
import { defineConfig, loadEnv } from 'vite'

const frontendRoot = fileURLToPath(new URL('.', import.meta.url))
const monorepoRoot = fileURLToPath(new URL('..', import.meta.url))

export default defineConfig(({ mode }) => {
  const { APP_PORT = '8081' } = loadEnv(mode, monorepoRoot, 'APP_PORT')
  const { API_PROXY_TARGET } = loadEnv(mode, frontendRoot, 'API_PROXY_TARGET')
  const proxy = {
    '/api': { target: API_PROXY_TARGET || `http://127.0.0.1:${APP_PORT}`, changeOrigin: true },
  }
  return {
    server: { host: '127.0.0.1', port: 5173, strictPort: true, proxy },
    preview: { host: '127.0.0.1', port: 4173, strictPort: true, proxy },
  }
})
