// H5 uses the normal same-origin ICP session. Android keeps its cookie inside the native client.
export class ApiError extends Error {
  constructor(
    public status: number,
    public code: string,
  ) {
    super(code)
  }
}

type Method = 'GET' | 'POST' | 'PUT' | 'DELETE'
interface Reply {
  status: number
  data: string
}
interface Call {
  action: 'request' | 'connect' | 'export' | 'forget' | 'localRead' | 'localWrite' | 'localExport'
  key?: string
  values?: Record<string, string | null>
  path?: string
  method?: Method
  headers?: Record<string, string>
  body?: string
  address?: string
  filename?: string
}
export const native = window.IcpNative
export const hasStorage = native?.storageVersion?.() === 1
export function online() {
  return native?.online?.() ?? navigator.onLine !== false
}
let generation = 0
export function cancelRequests() {
  generation++
}
let serial = 0
const pending = new Map<number, (result: Reply) => void>()
window.icpResult = (id, status, data) => {
  const done = pending.get(id)
  pending.delete(id)
  done?.({ status, data })
}

function invoke(call: Call): Promise<Reply> {
  return new Promise((resolve, reject) => {
    const id = ++serial
    pending.set(id, resolve)
    try {
      if (!native) throw new Error()
      native.invoke(id, JSON.stringify(call))
    } catch {
      pending.delete(id)
      reject(new ApiError(0, 'NETWORK_ERROR'))
    }
  })
}

async function transport(call: Call): Promise<Reply> {
  if (native) return invoke(call)
  return new Promise((resolve, reject) => {
    uni.request({
      url: '/api/v1' + call.path,
      method: call.method,
      data: call.body,
      header: call.headers,
      withCredentials: true,
      dataType: 'text',
      timeout: 25000,
      success(res) {
        resolve({ status: res.statusCode, data: String(res.data ?? '') })
      },
      fail() {
        reject(new ApiError(0, 'NETWORK_ERROR'))
      },
    })
  })
}

function decode<T>({ status, data }: Reply): T {
  let value
  if (data) {
    try {
      value = JSON.parse(data)
    } catch {
      throw new ApiError(status, 'BAD_SERVER')
    }
  }
  if (status < 200 || status >= 300) {
    const code = value?.code || (status === 0 ? 'NETWORK_ERROR' : 'HTTP_' + status)
    if (status === 401 && (code === 'SESSION_EXPIRED' || code === 'UNAUTHENTICATED'))
      window.dispatchEvent(new Event('icp:expired'))
    if (
      status === 403 &&
      (code === 'APP_DISABLED' || code === 'TENANT_ACCESS_DENIED' || code === 'FORBIDDEN')
    )
      window.dispatchEvent(new Event('icp:check-access'))
    throw new ApiError(status, code)
  }
  return value as T
}

export async function connect(address: string) {
  const reply = await invoke({ action: 'connect', address })
  return decode<{ address: string }>(reply).address
}
export async function forgetSession() {
  if (native) decode(await invoke({ action: 'forget' }))
}
export async function readLocal<T>(address: string, key: string): Promise<T | null> {
  const { value } = decode<{ value: string | null }>(await invoke({ action: 'localRead', address, key }))
  return value === null ? null : JSON.parse(value)
}
export async function writeLocal(address: string, key: string, data: unknown) {
  decode(await invoke({
    action: 'localWrite', address, values: { [key]: data === null ? null : JSON.stringify(data) },
  }))
}
export async function exportLocal(address: string, filename: string, body: string) {
  decode(await invoke({ action: 'localExport', address, filename, body }))
}

export async function remote<T = void>(
  path: string,
  method: Method = 'GET',
  body?: unknown,
  extra: Record<string, string> = {},
): Promise<T> {
  const revision = generation
  const check = () => {
    if (revision !== generation) throw new ApiError(0, 'CANCELLED')
  }
  const headers: Record<string, string> = { Accept: 'application/json', ...extra }
  const login = path === '/auth/login' && method === 'POST'
  const send = async () => {
    if (method !== 'GET') {
      const csrf = await remote<{ headerName: string; token: string }>('/auth/csrf')
      check()
      if (!csrf?.headerName || !csrf.token) throw new ApiError(0, 'BAD_SERVER')
      headers[csrf.headerName] = csrf.token
      if (body !== undefined) headers['Content-Type'] = 'application/json'
    }
    const response = await transport({ action: 'request', path, method, headers, body: JSON.stringify(body) })
    check()
    return decode<T>(response)
  }
  try {
    return await send()
  } catch (e) {
    if (!login || !(e instanceof ApiError) || e.status !== 403 || e.code !== 'CSRF_INVALID') throw e
    return send()
  }
}

type BusinessStore = {
  request: (path: string, method: Method, body: unknown, extra: Record<string, string>) => Promise<unknown>
  export: (path: string, filename: string) => Promise<void>
}
let store: BusinessStore | undefined
export function installStore(value: BusinessStore) {
  store = value
}
export async function api<T = void>(
  path: string, method: Method = 'GET', body?: unknown, extra: Record<string, string> = {},
): Promise<T> {
  if (store && /^\/(weight(?:[/?]|$)|tenants\/[^/]+\/ledger\/)/.test(path))
    return await store.request(path, method, body, extra) as T
  return remote<T>(path, method, body, extra)
}

export async function download(path: string, filename: string) {
  if (store) return store.export(path, filename)
  if (native) {
    decode(await invoke({ action: 'export', path, filename, method: 'GET' }))
    return
  }
  const response = await fetch('/api/v1' + path, { credentials: 'same-origin', cache: 'no-store' })
  if (!response.ok) return decode<void>({ status: response.status, data: await response.text() })
  if (!response.headers.get('Content-Type')?.includes('csv')) throw new ApiError(0, 'BAD_SERVER')
  const url = URL.createObjectURL(await response.blob())
  const anchor = document.createElement('a')
  anchor.href = url
  anchor.download = filename
  anchor.click()
  setTimeout(() => URL.revokeObjectURL(url), 60000)
}
