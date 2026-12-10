const TOKEN_KEY = 'scentstation.admin.jwt'
const GET_CACHE_TTL_MS = 10_000
const env = (import.meta as { env?: Record<string, string | undefined> }).env ?? {}
const API_BASE_URL = (env.VITE_GATEWAY_URL || '').replace(/\/$/, '')

const getCache = new Map<string, { expiresAt: number; data: unknown }>()
const inFlightGets = new Map<string, Promise<unknown>>()

export function clearApiCache() {
  getCache.clear()
  inFlightGets.clear()
}

export class ApiError extends Error {
  readonly status: number
  readonly details?: unknown

  constructor(
    message: string,
    status: number,
    details?: unknown,
  ) {
    super(message)
    this.status = status
    this.details = details
  }
}

export const authToken = {
  get: () => sessionStorage.getItem(TOKEN_KEY),
  set: (token: string) => { clearApiCache(); sessionStorage.setItem(TOKEN_KEY, token) },
  clear: () => { clearApiCache(); sessionStorage.removeItem(TOKEN_KEY) },
}

function requiresAuthentication(path: string, method: string): boolean {
  const route = path.split('?', 1)[0]
  return !(
    (method === 'GET' && route === '/api/auth/tenants')
    || (method === 'POST' && [
      '/api/auth/login',
      '/api/auth/register',
      '/api/auth/register-staff',
      '/api/auth/register-staff-account',
    ].includes(route))
  )
}

function unauthorizedError(): ApiError {
  const message = errorMessage(undefined, 401)
  authToken.clear()
  window.dispatchEvent(new CustomEvent('scentstation:unauthorized', { detail: message }))
  return new ApiError(message, 401, { status: 401, error: 'UNAUTHORIZED', message })
}

function isCacheableGet(path: string, method: string): boolean {
  return method === 'GET' && !path.startsWith('/api/auth/me')
}

function errorMessage(payload: unknown, status: number): string {
  const backendDetail = payload && typeof payload === 'object'
    ? (['detail', 'message', 'error']
        .map((key) => (payload as Record<string, unknown>)[key])
        .find((value): value is string => typeof value === 'string' && value.trim().length > 0))
    : undefined
  if (status === 401) return 'Phiên đăng nhập không hợp lệ hoặc đã hết hạn.'
  if (status === 403) {
    if (backendDetail && backendDetail.toLowerCase() !== 'forbidden') {
      return `Bạn không có quyền truy cập chức năng này (${backendDetail}).`
    }
    return 'Bạn không có quyền truy cập chức năng này.'
  }
  if (status === 404) return 'Không tìm thấy dữ liệu được yêu cầu.'
  if (status === 408) return 'Hết thời gian chờ phản hồi từ máy chủ. Vui lòng thử lại.'
  if (status === 429) return 'Quá nhiều yêu cầu trong thời gian ngắn. Vui lòng đợi vài giây rồi bấm Thử lại.'
  if (status >= 500) return 'Dịch vụ đang gặp lỗi nội bộ. Vui lòng thử lại sau.'
  if (backendDetail) return backendDetail
  return `Không thể hoàn thành yêu cầu (HTTP ${status}).`
}

export async function api<T>(path: string, init: RequestInit = {}): Promise<T> {
  const method = (init.method ?? 'GET').toUpperCase()
  const token = authToken.get()
  if (!token && requiresAuthentication(path, method)) {
    throw unauthorizedError()
  }
  const cacheable = isCacheableGet(path, method)
  const cacheKey = `${token ?? ''}:${path}`

  if (!cacheable && method !== 'GET') {
    getCache.clear()
  }

  if (cacheable) {
    const cached = getCache.get(cacheKey)
    if (cached && cached.expiresAt > Date.now()) {
      return cached.data as T
    }
    const existing = inFlightGets.get(cacheKey)
    if (existing) {
      return existing as Promise<T>
    }
  }

  const run = (async (): Promise<T> => {
    const headers = new Headers(init.headers)
    headers.set('Accept', 'application/json')
    if (token) headers.set('Authorization', `Bearer ${token}`)
    if (init.body && !(init.body instanceof FormData)) headers.set('Content-Type', 'application/json')

    let response: Response
    try {
      response = await fetch(`${API_BASE_URL}${path}`, {
        ...init,
        headers,
        cache: method === 'GET' ? 'no-store' : init.cache,
      })
    } catch (error) {
      throw new ApiError('Không thể kết nối đến máy chủ backend.', 0, error)
    }

    const contentType = response.headers.get('content-type') ?? ''
    const payload = response.status === 204
      ? undefined
      : contentType.includes('json')
        ? await response.json().catch(() => undefined)
        : await response.text().catch(() => undefined)

    if (!response.ok) {
      const message = errorMessage(payload, response.status)
      if (response.status === 401) {
        throw unauthorizedError()
      } else if (response.status === 403 && authToken.get()) {
        window.dispatchEvent(new Event('scentstation:forbidden'))
      }
      throw new ApiError(message, response.status, payload)
    }

    if (cacheable) {
      getCache.set(cacheKey, { expiresAt: Date.now() + GET_CACHE_TTL_MS, data: payload })
    }
    return payload as T
  })()

  if (cacheable) {
    inFlightGets.set(cacheKey, run)
    try {
      return await run
    } finally {
      inFlightGets.delete(cacheKey)
    }
  }
  return run
}

export async function download(path: string, filename: string, accept = 'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet'): Promise<void> {
  const headers = new Headers({ Accept: accept })
  const token = authToken.get()
  if (!token && requiresAuthentication(path, 'GET')) {
    throw unauthorizedError()
  }
  if (token) headers.set('Authorization', `Bearer ${token}`)
  const response = await fetch(`${API_BASE_URL}${path}`, { headers })
  if (!response.ok) {
    const payload = await response.json().catch(() => undefined)
    if (response.status === 401) throw unauthorizedError()
    throw new ApiError(errorMessage(payload, response.status), response.status, payload)
  }
  const url = URL.createObjectURL(await response.blob())
  const anchor = document.createElement('a')
  anchor.href = url; anchor.download = filename; anchor.click()
  URL.revokeObjectURL(url)
}

export const query = (values: Record<string, string | number | boolean | readonly (string | number)[] | null | undefined>) => {
  const search = new URLSearchParams()
  Object.entries(values).forEach(([key, value]) => {
    if (Array.isArray(value)) value.forEach((item) => search.append(key, String(item)))
    else if (value !== undefined && value !== null && value !== '') search.set(key, String(value))
  })
  const encoded = search.toString()
  return encoded ? `?${encoded}` : ''
}
