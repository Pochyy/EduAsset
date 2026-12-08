import { defineConfig } from 'vitest/config'
import react from '@vitejs/plugin-react'

// UI tests for the QA 2 test cases. They render the real screens in jsdom against a fake
// backend (src/test/fakeBackend.ts), so no server needs to run.
export default defineConfig({
  plugins: [react()],
  server: { fs: { allow: ['..'] } },
  test: {
    environment: 'jsdom',
    setupFiles: ['./src/test/setup.ts'],
    include: ['src/**/*.test.tsx'],
    css: false,
    testTimeout: 20000,
  },
})
