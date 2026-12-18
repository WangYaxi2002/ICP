import { spawnSync } from 'node:child_process'
import { resolve } from 'node:path'
const [app, mode] = process.argv.slice(2)
if (!['ledger', 'weight'].includes(app) || !['dev', 'build'].includes(mode))
  throw Error('Choose ledger or weight, then dev or build')
const command =
  mode === 'build'
    ? ['build']
    : ['--host', '127.0.0.1', '--port', app === 'ledger' ? '5181' : '5182']
const result = spawnSync(
  process.execPath,
  [resolve('node_modules/@dcloudio/vite-plugin-uni/bin/uni.js'), ...command, '-p', 'h5'],
  {
    stdio: 'inherit',
    env: { ...process.env, VITE_ICP_APP: app, UNI_OUTPUT_DIR: resolve('dist', app) },
  },
)
if (result.error) throw result.error
process.exitCode = result.status ?? 1
