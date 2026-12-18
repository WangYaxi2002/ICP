import { readFileSync } from 'node:fs'
function read(path) {
  return JSON.parse(readFileSync(new URL(path, import.meta.url), 'utf8'))
}
function keys(obj, prefix = '') {
  return Object.entries(obj).flatMap(([key, value]) =>
    typeof value === 'string' && value.trim()
      ? [prefix + key]
      : value && typeof value === 'object'
        ? keys(value, prefix + key + '.')
        : (() => {
            throw Error('Empty locale value: ' + prefix + key)
          })(),
  )
}
for (const directory of ['locales', 'admin', 'apps', 'ledger', 'weight', 'games', 'games/boards']) {
  const a = keys(read('../src/' + directory + '/zh-CN.json')).sort()
  const b = keys(read('../src/' + directory + '/en-US.json')).sort()
  if (JSON.stringify(a) !== JSON.stringify(b))
    throw Error(
      directory +
        ' translation keys differ: ' +
        [...a.filter((k) => !b.includes(k)), ...b.filter((k) => !a.includes(k))].join(', '),
    )
  console.log(directory + ' — ' + a.length + ' bilingual messages')
}
