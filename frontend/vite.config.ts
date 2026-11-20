import { loadEnv } from 'vite';
import { defineConfig } from 'vitest/config';
import react from '@vitejs/plugin-react';

export default defineConfig(({ mode }) => {
  const env = loadEnv(mode, process.cwd(), '');
  const apiTarget = env.VITE_API_PROXY || 'http://localhost:8080';

  return {
    plugins: [react()],
    server: {
      port: 5173,
      proxy: {
        '/api': { target: apiTarget, changeOrigin: true, xfwd: true },
      },
    },
    preview: {
      port: 4173,
      proxy: {
        '/api': { target: apiTarget, changeOrigin: true, xfwd: true },
      },
    },
    build: {
      sourcemap: false,
      chunkSizeWarningLimit: 1500,
    },
    test: {
      // Default is node so pure-logic tests stay fast. DOM tests opt in with
      // `// @vitest-environment jsdom` (environmentMatchGlobs was removed in Vitest 3).
      environment: 'node',
      include: ['src/**/*.test.ts', 'src/**/*.test.tsx'],
      setupFiles: ['src/test/mb-cov/setup.ts'],
      // A cold run (first jsdom + Mantine transform) can exceed the 5 s default on slower machines.
      testTimeout: 15000,
      coverage: {
        provider: 'v8',
        reporter: ['text', 'text-summary', 'html', 'lcov', 'json-summary'],
        // lcov reporter writes coverage/lcov.info (SonarQube).
        reportsDirectory: 'coverage',
        include: ['src/**/*.{ts,tsx}'],
        exclude: [
          // Specs assert behavior; they are not product code.
          'src/**/*.test.ts',
          'src/**/*.test.tsx',
          // Harness, fixtures, and polyfills live only for the test run.
          'src/test/**',
          // Process bootstrap (createRoot); no unit-testable behavior.
          'src/main.tsx',
          // Ambient declarations (vite-env.d.ts and any other *.d.ts) have no runtime.
          'src/**/*.d.ts',
          // src/api/types.ts is intentionally NOT excluded: it exports the runtime
          // CUSTOM_FIELD_TYPES tuple, so it is not a type-only module.
        ],
        thresholds: {
          lines: 90,
          statements: 90,
          functions: 90,
          // The suite holds above 82; 90 is not robust for the remaining UI branches.
          branches: 82,
        },
      },
    },
  };
});
