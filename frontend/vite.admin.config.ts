import { mergeConfig } from 'vite'
import base from './vite.config'

/**
 * The admin console on its OWN origin (#21 Phase 4a, ADR-0001 §8.5): port 5174, talking only to
 * the staff BFF (bff-backoffice, :8180), which signs staff in at idp-workforce (password + passkey)
 * through the staff gateway (:8190). The org portals stay on :5173 with the customer BFF; the two
 * origins share no cookie, session or token.
 *
 *   bun run dev:admin     → http://localhost:5174/admin/
 */
export default mergeConfig(base, {
  server: {
    port: 5174,
    strictPort: true,
    proxy: {
      '/bff': { target: 'http://localhost:8180', changeOrigin: true },
      '/api': { target: 'http://localhost:8180', changeOrigin: true },
    },
  },
})
