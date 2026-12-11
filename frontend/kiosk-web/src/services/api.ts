import type {
  AuthResponse,
  DispensingResponse,
  EffectivePrice,
  LocationSummary,
  Machine,
  OrderResponse,
  PaymentResponse,
  Principal,
  Product,
  Slot,
  SlotStock,
  TenantSummary,
  TrialConfirmationResponse,
} from '../types/api'

const env = (import.meta as { env?: Record<string, string | undefined> }).env ?? {}
const API_BASE_URL = (env.VITE_API_BASE_URL || '').replace(/\/$/, '')
const TOKEN_KEY = 'scentstation.kiosk.access-token'
const CATALOG_CACHE_TTL_MS = 5_000

const getCache = new Map<string, { expiresAt: number; data: unknown }>()
const inFlightGets = new Map<string, Promise<unknown>>()

export function clearKioskCache() {
  getCache.clear()
  inFlightGets.clear()
}

export class ApiError extends Error {
  readonly status: number
  readonly details?: unknown

  constructor(
    status: number,
    message: string,
    details?: unknown,
  ) {
    super(message)
    this.name = 'ApiError'
    this.status = status
    this.details = details
  }
}

export const authToken = {
  get: () => sessionStorage.getItem(TOKEN_KEY),
  set: (token: string) => { clearKioskCache(); sessionStorage.setItem(TOKEN_KEY, token) },
  clear: () => { clearKioskCache(); sessionStorage.removeItem(TOKEN_KEY) },
}

function isCacheableCatalogGet(path: string, method: string): boolean {
  return method === 'GET' && (
    path.startsWith('/api/machines/')
    || path.startsWith('/api/products')
    || path.startsWith('/api/pricing/')
  )
}

function errorMessage(status: number, body: unknown) {
  if (body && typeof body === 'object') {
    const value = body as Record<string, unknown>
    const message = value.message ?? value.detail ?? value.error
    if (typeof message === 'string' && message.trim()) return message
  }
  if (status === 401) return 'Phiên đăng nhập không hợp lệ hoặc đã hết hạn.'
  if (status === 403) return 'Tài khoản không có quyền thực hiện thao tác này.'
  if (status === 404) return 'Không tìm thấy dữ liệu được yêu cầu.'
  if (status === 409) return 'Trạng thái máy, đầu phun hoặc giao dịch không còn hợp lệ.'
  if (status >= 500) return 'Dịch vụ đang gián đoạn. Vui lòng thử lại sau.'
  return `Yêu cầu thất bại (HTTP ${status}).`
}

async function request<T>(path: string, init: RequestInit = {}, includeAuth = true): Promise<T> {
  const method = (init.method ?? 'GET').toUpperCase()
  const token = authToken.get()
  const cacheable = isCacheableCatalogGet(path, method)
  const cacheKey = `${token ?? ''}:${path}`

  if (method !== 'GET') {
    getCache.clear()
  }

  if (cacheable) {
    const cached = getCache.get(cacheKey)
    if (cached && cached.expiresAt > Date.now()) {
      return cached.data as T
    }
  }
  if (method === 'GET') {
    const existing = inFlightGets.get(cacheKey)
    if (existing) {
      return existing as Promise<T>
    }
  }

  const run = (async (): Promise<T> => {
    const headers = new Headers(init.headers)
    headers.set('Accept', 'application/json')
    if (init.body) headers.set('Content-Type', 'application/json')
    if (includeAuth && token) headers.set('Authorization', `Bearer ${token}`)

    let response: Response
    try {
      response = await fetch(`${API_BASE_URL}${path}`, {
        ...init,
        headers,
        cache: method === 'GET' ? 'no-store' : init.cache,
      })
    } catch (error) {
      if (error instanceof DOMException && error.name === 'AbortError') {
        throw new ApiError(408, 'Hết thời gian chờ phản hồi từ hệ thống. Vui lòng kiểm tra lại trạng thái giao dịch.', error)
      }
      throw new ApiError(0, 'Không thể kết nối đến hệ thống ScentStation.', error)
    }

    const text = await response.text()
    let body: unknown
    if (text) {
      try { body = JSON.parse(text) } catch { body = text }
    }
    if (!response.ok) {
      const message = errorMessage(response.status, body)
      if (includeAuth && response.status === 401) {
        authToken.clear()
        window.dispatchEvent(new CustomEvent('scentstation:kiosk-unauthorized', { detail: message }))
      }
      throw new ApiError(response.status, message, body)
    }
    if (cacheable) {
      getCache.set(cacheKey, { expiresAt: Date.now() + CATALOG_CACHE_TTL_MS, data: body })
    }
    return body as T
  })()

  if (method === 'GET') {
    inFlightGets.set(cacheKey, run)
    try {
      return await run
    } finally {
      inFlightGets.delete(cacheKey)
    }
  }
  return run
}

export const kioskApi = {
  async login(username: string, password: string) {
    authToken.clear()
    const response = await request<AuthResponse>('/api/auth/login', {
      method: 'POST',
      body: JSON.stringify({ username, password }),
    }, false)
    authToken.set(response.token)
    return response
  },
  async register(payload: { username: string; email: string; password: string; fullName: string }) {
    return request<AuthResponse>('/api/auth/register', {
      method: 'POST',
      body: JSON.stringify(payload),
    }, false)
  },
  me: () => request<Principal>('/api/auth/me'),
  tenants: () => request<TenantSummary[]>('/api/auth/tenants', {}, false),
  logout: async () => {
    try { await request<void>('/api/auth/logout', { method: 'POST' }) }
    finally { authToken.clear() }
  },
  machines: (tenantId: number) => request<Machine[]>(`/api/machines?tenantId=${tenantId}`),
  locations: (tenantId: number) => request<LocationSummary[]>(`/api/locations?tenantId=${tenantId}`),
  machine: (machineId: number) => request<Machine>(`/api/machines/${machineId}`),
  slots: (machineId: number) => request<Slot[]>(`/api/machines/${machineId}/slots`),
  slotStock: (tenantId: number, machineId: number) => request<SlotStock[]>(`/api/inventory/installations/slot-stock?tenantId=${tenantId}&machineId=${machineId}`),
  products: (tenantId: number) => request<Product[]>(`/api/products?tenantId=${tenantId}`),
  pricing: (tenantId: number, productId: number) => request<EffectivePrice>(`/api/pricing/products/${productId}?tenantId=${tenantId}`),
  createOrder: (payload: {
    customerId: number
    tenantId: string
    machineId: string
    slotId: string
    orderType: 'TRIAL'
    items: Array<{ productId: number; productName: string; unitPrice: number; quantity: number }>
  }) => request<OrderResponse>('/api/v1/orders', { method: 'POST', body: JSON.stringify(payload) }),
  createPayment: (orderId: number) => request<PaymentResponse>(`/api/v1/orders/${orderId}/payments/qr`, { method: 'POST' }),
  createTrialConfirmation: (payload: {
    machineId: string
    slotId: string
    productId: number
    productName: string
    unitPrice: number
    currency?: string
  }) => request<TrialConfirmationResponse>('/api/v1/orders/trial-confirmations', { method: 'POST', body: JSON.stringify(payload) }),
  trialConfirmation: (sessionId: string) => request<TrialConfirmationResponse>(`/api/v1/orders/trial-confirmations/${encodeURIComponent(sessionId)}`),
  payment: (reference: string) => request<PaymentResponse>(`/api/v1/payments/${encodeURIComponent(reference)}`),
  order: (orderId: number) => request<OrderResponse>(`/api/v1/orders/${orderId}`),
  dispensing: (orderId: number) => request<DispensingResponse>(`/api/v1/orders/${orderId}/dispensing`),
}
