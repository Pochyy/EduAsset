import { defineConfig } from 'vitest/config'
import react from '@vitejs/plugin-react'

// UI tests for the QA test cases. They render the real screens in jsdom and talk to the REAL
// EduAsset backend (default http://localhost:8080/api, or VITE_API_URL). Start the backend first;
// the tests sign in with the seed accounts and read and write the database it is connected to.
export default defineConfig({
  plugins: [react()],
  server: { fs: { allow: ['..'] } },
  test: {
    environment: 'jsdom',
    globalSetup: ['./src/test/globalSetup.ts'],
    setupFiles: ['./src/test/setup.ts'],
    include: ['src/**/*.test.tsx'],
    css: false,
    // One shared database: run the files one after another so they do not change each other's data
    // mid-test, and allow for real network and database time.
    fileParallelism: false,
    testTimeout: 90000,
    hookTimeout: 60000,
  },
})
