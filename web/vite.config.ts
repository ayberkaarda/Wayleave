import react from '@vitejs/plugin-react';
import type { Plugin } from 'vite';
import { defineConfig } from 'vitest/config';

const server = process.env['WAYLEAVE_URL'] ?? 'http://localhost:8080';

/** What nginx/default.conf.template answers in the container. The key is that of the demo stack. */
const config: Plugin = {
  name: 'config',
  configureServer({ middlewares }) {
    middlewares.use('/config.json', (_, response) => {
      response.setHeader('Content-Type', 'application/json');
      response.end(
        JSON.stringify({ sampleKey: process.env['SAMPLE_KEY'] ?? 'sample-admin-key-change-me-0123456789' }),
      );
    });
  },
};

export default defineConfig({
  plugins: [react(), config],
  // The web server allows fonts and scripts as files only, so nothing is built into the CSS.
  build: { assetsInlineLimit: 0 },
  server: { port: 5173, strictPort: true, proxy: { '/v1': server } },
  test: {
    environment: 'jsdom',
    include: ['src/**/*.test.{ts,tsx}'],
    setupFiles: ['src/test/setup.ts'],
    restoreMocks: true,
  },
});
