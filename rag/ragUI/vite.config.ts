import react from '@vitejs/plugin-react'
import { defineConfig } from 'vite'

// https://vite.dev/config/
export default defineConfig({
  plugins: [react()],
  server: {
    // During development the UI runs on http://localhost:5173 and the Spring Boot API on :8080.
    // The proxy forwards /api/* to Spring Boot, so the browser sees ONE origin: no CORS setup needed.
    proxy: {
      '/api': 'http://localhost:8080',
    },
  },
})
