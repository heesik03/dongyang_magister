import react from '@vitejs/plugin-react'
import { defineConfig, loadEnv } from 'vite'

export function resolveApiOrigin(rawApiUrl: string | undefined, requireHttps = false): string {
  const trimmed = rawApiUrl?.trim() ?? ''
  if (!trimmed) {
    if (requireHttps) throw new Error('Set VITE_API_URL to the Railway HTTPS origin in Vercel.')
    return ''
  }

  let parsed: URL
  try {
    parsed = new URL(trimmed)
  } catch {
    throw new Error('VITE_API_URL must be a valid origin URL.')
  }
  if (parsed.protocol !== 'https:' && (requireHttps || parsed.protocol !== 'http:')) {
    throw new Error('VITE_API_URL must use HTTPS on Vercel and HTTP or HTTPS elsewhere.')
  }
  if (trimmed !== parsed.origin && trimmed !== `${parsed.origin}/`) {
    throw new Error('VITE_API_URL must be an origin without credentials, path, query, or fragment.')
  }
  return parsed.origin
}

export function resolveConnectSrc(mode: string, apiOrigin: string): string {
  const sources = new Set<string>(["'self'"])
  if (mode === 'development') {
    sources.add('http://localhost:8080')
    sources.add('http://127.0.0.1:8080')
  }
  if (apiOrigin) sources.add(apiOrigin)
  return `connect-src ${Array.from(sources).join(' ')}`
}

// https://vite.dev/config/
export default defineConfig(({ command, mode }) => {
  const env = loadEnv(mode, process.cwd(), 'VITE_')
  const apiOrigin = resolveApiOrigin(
    env.VITE_API_URL,
    command === 'build' && process.env.VERCEL === '1',
  )
  const connectSrc = resolveConnectSrc(mode, apiOrigin)
  return {
    define: { 'import.meta.env.VITE_API_URL': JSON.stringify(apiOrigin) },
    plugins: [
      react(),
      {
        name: 'magister-csp-connect-src',
        transformIndexHtml(html) {
          return html.replace(/connect-src\s+[^;]+/, connectSrc)
        },
      },
    ],
    server: { proxy: { '/api': 'http://127.0.0.1:8080' } },
  }
})
