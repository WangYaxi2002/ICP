import { spawnSync } from 'node:child_process'
import { readFileSync, writeFileSync, mkdirSync, cpSync, copyFileSync, existsSync } from 'node:fs'
import { resolve } from 'node:path'
const names = { ledger: ['灵账', 'Ling Ledger'], weight: ['体重打卡', 'Weight Journal'] }
const selected = process.argv[2]
if (selected && !Object.hasOwn(names, selected)) throw Error('Unknown app')
for (const app of selected ? [selected] : Object.keys(names)) {
  const dir = resolve('dist/native', app),
    assets = resolve('dist', app)
  if (!existsSync(assets + '/index.html')) throw Error('Build the uni-app assets first')
  for (const sub of ['values-zh', 'values', 'mipmap-nodpi'])
    mkdirSync(dir + '/res/' + sub, { recursive: true })
  cpSync('android/res', dir + '/res', { recursive: true })
  writeFileSync(
    dir + '/AndroidManifest.xml',
    readFileSync('android/AndroidManifest.xml', 'utf8').replace('APP_ID', app),
  )
  for (const [index, locale] of ['values-zh', 'values'].entries()) {
    writeFileSync(
      dir + '/res/' + locale + '/app.xml',
      '<resources><string name="app_name">' + names[app][index] + '</string></resources>',
    )
  }
  copyFileSync('art/' + app + '/icon.png', dir + '/res/mipmap-nodpi/ic_launcher.png')
  const args = [
    'android/build.sh',
    dir + '/AndroidManifest.xml',
    dir + '/res',
    'android/java',
    resolve('dist', 'icp-' + app + '.apk'),
    '--assets',
    assets,
  ]
  const result = spawnSync('bash', args, { stdio: 'inherit' })
  if (result.error) throw result.error
  if (result.status !== 0) process.exit(result.status ?? 1)
}
