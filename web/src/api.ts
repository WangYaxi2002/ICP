const root = '/api/v1'
export class ApiError extends Error {
  constructor(
    public status: number,
    public code: string,
  ) {
    super(code)
  }
}
async function requestResponse(path: string, options: RequestInit): Promise<Response> {
  let response: Response
  try {
    response = await fetch(root + path, {
      credentials: 'same-origin',
      cache: 'no-store',
      ...options,
    })
  } catch {
    throw new ApiError(0, 'NETWORK_ERROR')
  }
  if (!response.ok) {
    let data: { code?: string } = {}
    try {
      data = await response.json()
    } catch {
      /* Some proxies return HTML. */
    }
    if (
      response.status === 401 &&
      (data.code === 'SESSION_EXPIRED' || data.code === 'UNAUTHENTICATED')
    ) {
      window.dispatchEvent(new Event('icp:session-expired'))
    }
    throw new ApiError(response.status, data.code || 'HTTP_' + response.status)
  }
  return response
}
export async function getFile(path: string, signal: AbortSignal): Promise<Blob> {
  const response = await requestResponse(path, { signal, redirect: 'error' })
  return response.blob()
}
async function request<T>(path: string, options: RequestInit = {}): Promise<T> {
  const response = await requestResponse(path, options)
  if (response.status === 204) return undefined as T
  const body = await response.text()
  return body ? (JSON.parse(body) as T) : (undefined as T)
}
export async function api<T>(path: string, options: RequestInit = {}): Promise<T> {
  const method = (options.method || 'GET').toUpperCase()
  if (['GET', 'HEAD', 'OPTIONS'].includes(method)) return request<T>(path, options)
  const login = method === 'POST' && path === '/auth/login'
  async function submit(retried: boolean): Promise<T> {
    const csrf = await request<{ token: string; headerName: string }>('/auth/csrf')
    const headers = new Headers(options.headers)
    headers.set(csrf.headerName, csrf.token)
    if (typeof options.body === 'string') headers.set('Content-Type', 'application/json')
    try {
      return await request<T>(path, { ...options, headers })
    } catch (error) {
      // The CSRF filter rejects the login before it reaches the authentication handler.
      if (
        !login ||
        !(error instanceof ApiError) ||
        error.status !== 403 ||
        error.code !== 'CSRF_INVALID'
      )
        throw error
      if (retried) throw new ApiError(403, 'LOGIN_SESSION_INVALID')
      return submit(true)
    }
  }
  return submit(false)
}
export const send = <T>(path: string, method: string, body?: unknown) =>
  api<T>(path, { method, body: body === undefined ? undefined : JSON.stringify(body) })
export function errorText(err: unknown, t: (key: string) => string): string {
  if (err instanceof ApiError) {
    const codeKey = 'errors.' + err.code
    const translated = t(codeKey)
    if (translated !== codeKey) return translated
    return t(
      (
        {
          400: 'errors.INVALID_INPUT',
          401: 'errors.UNAUTHORIZED',
          403: 'errors.FORBIDDEN',
          404: 'errors.NOT_FOUND',
          409: 'errors.CONFLICT',
          410: 'errors.INVITE_INVALID',
        } as Record<number, string>
      )[err.status] || 'errors.UNKNOWN',
    )
  }
  return t('errors.UNKNOWN')
}
