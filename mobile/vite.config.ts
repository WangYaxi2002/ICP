import { defineConfig } from 'vite'
import { resolve } from 'node:path'
import uni from '@dcloudio/vite-plugin-uni'

const app = process.env.VITE_ICP_APP
if (app !== 'ledger' && app !== 'weight')
  throw Error('Choose a mobile app with npm run dev:ledger or dev:weight')
export default defineConfig({
  plugins: [uni()],
  resolve: {
    alias: {
      'icp-business': resolve(__dirname, app + '/Home.vue'),
      'icp-hero': resolve(__dirname, 'art/' + app + '/hero.svg'),
    },
  },
  server: {
    host: '127.0.0.1',
    strictPort: true,
    // uni-app defaults to strict: false, which would bypass Vite's file deny list.
    fs: {
      strict: true,
      allow: [__dirname, resolve(__dirname, '../web/src')],
      deny: ['.env', '.env.*', '*.{crt,pem}', '**/*.apk', '**/.icp-apk.*'],
    },
    proxy: {
      '/api': { target: process.env.ICP_DEV_API || 'http://127.0.0.1:3000', changeOrigin: true },
    },
  },
  build: {
    target: 'chrome90',
    outDir: resolve(__dirname, 'dist/' + app),
    emptyOutDir: true,
    sourcemap: false,
  },
})
