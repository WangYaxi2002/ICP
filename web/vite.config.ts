import { defineConfig } from 'vite'
import vue from '@vitejs/plugin-vue'
export default defineConfig({
  plugins: [vue()],
  // Keep shared icons together without loading application pages on sign-in.
  build: { rollupOptions: { output: { experimentalMinChunkSize: 4096 } } },
  server: {
    proxy: { '/api': process.env.ICP_DEV_API || 'http://127.0.0.1:3000' },
  },
})
