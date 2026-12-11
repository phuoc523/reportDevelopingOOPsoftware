import { useCallback, useEffect, useMemo, useRef, useState } from 'react'
import type { FormEvent } from 'react'
import { QRCodeSVG } from 'qrcode.react'
import './App.css'
import { WifiSetupModal } from './components/WifiSetupModal'
import { ApiError, authToken, clearKioskCache, kioskApi } from './services/api'
import type { DispensingResponse, KioskItem, LocationSummary, Machine, OrderResponse, PaymentResponse, Principal, TenantSummary, TrialConfirmationResponse } from './types/api'
import { availabilityText, dispensingStatusText, formatCountdown, slotEffectiveDose, slotEstimatedSprays, slotStockIssue } from './utils/kioskHelpers.ts'

type Screen = 'catalog' | 'confirm' | 'payment' | 'dispensing' | 'result'
const configuredMachineId = Number(import.meta.env.VITE_KIOSK_MACHINE_ID || '9101')
const SAVED_TENANT_KEY = 'scentstation.kiosk.tenant-id'
const SAVED_MACHINE_KEY = 'scentstation.kiosk.machine-id'
const money = (value: number, currency = 'VND') => new Intl.NumberFormat('vi-VN', { style: 'currency', currency, maximumFractionDigits: 0 }).format(value)
const readableError = (error: unknown) => error instanceof Error ? error.message : 'Không thể hoàn thành yêu cầu. Vui lòng thử lại.'

function rewriteConfirmUrlWithLanIp(confirmUrl: string, lanIp: string | null): string {
  if (!lanIp) return confirmUrl
  try {
    const parsed = new URL(confirmUrl)
    parsed.hostname = lanIp
    return parsed.toString()
  } catch {
    return confirmUrl
  }
}

async function fetchCurrentLanIp(): Promise<string | null> {
  try {
    const res = await fetch('/__kiosk-network', { cache: 'no-store' })
    if (!res.ok) return null
    const data = await res.json() as { ip?: string | null }
    return typeof data.ip === 'string' && data.ip.trim() ? data.ip.trim() : null
  } catch {
    return null
  }
}

function isPaymentQrData(qrPayload: string, reference: string) {
  try {
    const data: unknown = JSON.parse(qrPayload)
    if (!data || typeof data !== 'object' || Array.isArray(data)) return false
    const payload = data as Record<string, unknown>
    return Object.keys(payload).length === 2
      && payload.type === 'SCENTSTATION_PAYMENT'
      && payload.paymentReference === reference
  } catch {
    return false
  }
}

function App() {
  const [principal, setPrincipal] = useState<Principal | null>(null)
  const [tenants, setTenants] = useState<TenantSummary[]>([])
  const [selectedTenantId, setSelectedTenantId] = useState<number | null>(() => {
    const saved = Number(sessionStorage.getItem(SAVED_TENANT_KEY) || '')
    return Number.isInteger(saved) && saved > 0 ? saved : null
  })
  const [availableMachines, setAvailableMachines] = useState<Machine[]>([])
  const [locations, setLocations] = useState<LocationSummary[]>([])
  const [activeMachineId, setActiveMachineId] = useState<number | null>(() => {
    const saved = Number(sessionStorage.getItem(SAVED_MACHINE_KEY) || '')
    return Number.isInteger(saved) && saved > 0 ? saved : null
  })
  const [machine, setMachine] = useState<Machine | null>(null)
  const [items, setItems] = useState<KioskItem[]>([])
  const [selected, setSelected] = useState<KioskItem | null>(null)
  const [screen, setScreen] = useState<Screen>('catalog')
  const [order, setOrder] = useState<OrderResponse | null>(null)
  const [payment, setPayment] = useState<PaymentResponse | null>(null)
  const [trialSession, setTrialSession] = useState<TrialConfirmationResponse | null>(null)
  const [trialSessionLoading, setTrialSessionLoading] = useState(false)
  const [dispensing, setDispensing] = useState<DispensingResponse | null>(null)
  const [loading, setLoading] = useState(true)
  const [busy, setBusy] = useState(false)
  const [backendOffline, setBackendOffline] = useState(false)
  const [nowMs, setNowMs] = useState(() => Date.now())
  const [resultCountdown, setResultCountdown] = useState<number | null>(null)
  const [error, setError] = useState('')
  const [username, setUsername] = useState('')
  const [password, setPassword] = useState('')
  const [authMode, setAuthMode] = useState<'login' | 'register'>('login')
  const [registerStep, setRegisterStep] = useState<1 | 2>(1)
  const [regFullName, setRegFullName] = useState('')
  const [regEmail, setRegEmail] = useState('')
  const [regConfirmPassword, setRegConfirmPassword] = useState('')
  const [authNotice, setAuthNotice] = useState('')
  const [wifiModalOpen, setWifiModalOpen] = useState(false)
  const [catalogQuery, setCatalogQuery] = useState('')
  const [catalogSort, setCatalogSort] = useState<'featured' | 'price-asc' | 'price-desc'>('featured')
  const [onlyAvailable, setOnlyAvailable] = useState(false)
  const creatingRef = useRef(false)
  const paymentReference = payment?.reference
  const paymentStatus = payment?.status
  const paymentQrDataValid = payment ? isPaymentQrData(payment.qrPayload, payment.reference) : false

  const machineReady = Boolean(!backendOffline
    && machine?.deviceRegistrationStatus === 'ACTIVE'
    && machine.operationalStatus === 'ONLINE'
    && machine.maintenanceChecklistComplete
    && machine.postMaintenanceTestPassed)

  const loadCatalog = useCallback(async (actor: Principal, preferredTenantId?: number | null, preferredMachineId?: number | null) => {
    if (!actor.grants.includes('KIOSK_ORDER')) throw new Error('Tài khoản chưa có quyền tạo đơn tại Kiosk.')

    const isGlobalCustomer = actor.roles.includes('CUSTOMER') && actor.tenantId === null
    const allTenants = await kioskApi.tenants().catch(() => [] as TenantSummary[])
    const scopedTenants = isGlobalCustomer
      ? allTenants
      : actor.tenantId
        ? allTenants.filter((t) => t.id === actor.tenantId)
        : allTenants
    setTenants(scopedTenants)

    let targetTenantId = preferredTenantId
      ?? (actor.tenantId && !isGlobalCustomer ? actor.tenantId : null)
      ?? selectedTenantId
      ?? scopedTenants[0]?.id
      ?? null

    if (targetTenantId && scopedTenants.length > 0 && !scopedTenants.some((t) => t.id === targetTenantId)) {
      targetTenantId = scopedTenants[0].id
    }

    let machineList: Machine[] = []
    let locationList: LocationSummary[] = []

    if (targetTenantId) {
      const [mList, lList] = await Promise.all([
        kioskApi.machines(targetTenantId).catch(() => [] as Machine[]),
        kioskApi.locations(targetTenantId).catch(() => [] as LocationSummary[]),
      ])
      machineList = mList
      locationList = lList

      // Nếu người dùng chưa chủ động chọn thương hiệu khác mà thương hiệu đầu tiên chưa có máy, tự chọn thương hiệu có máy
      if (!preferredTenantId && machineList.length === 0 && isGlobalCustomer && scopedTenants.length > 1) {
        for (const candidate of scopedTenants) {
          if (candidate.id === targetTenantId) continue
          const candidateMachines = await kioskApi.machines(candidate.id).catch(() => [] as Machine[])
          if (candidateMachines.length > 0) {
            targetTenantId = candidate.id
            machineList = candidateMachines
            locationList = await kioskApi.locations(candidate.id).catch(() => [] as LocationSummary[])
            break
          }
        }
      }
    }

    setSelectedTenantId(targetTenantId)
    if (targetTenantId) sessionStorage.setItem(SAVED_TENANT_KEY, String(targetTenantId))
    setAvailableMachines(machineList)
    setLocations(locationList)

    let targetMachine: Machine | null = null
    const requestedMachineId = preferredMachineId ?? activeMachineId
    if (requestedMachineId && machineList.some((m) => m.id === requestedMachineId)) {
      targetMachine = machineList.find((m) => m.id === requestedMachineId) ?? null
    } else if (machineList.some((m) => m.id === configuredMachineId)) {
      targetMachine = machineList.find((m) => m.id === configuredMachineId) ?? null
    } else if (machineList.length > 0) {
      targetMachine = machineList.find((m) => m.operationalStatus === 'ONLINE') ?? machineList[0]
    }

    if (!targetMachine) {
      setActiveMachineId(null)
      setMachine(null)
      setItems([])
      setSelected(null)
      setBackendOffline(false)
      return
    }

    setActiveMachineId(targetMachine.id)
    sessionStorage.setItem(SAVED_MACHINE_KEY, String(targetMachine.id))

    const [machineData, slotData] = await Promise.all([
      kioskApi.machine(targetMachine.id),
      kioskApi.slots(targetMachine.id),
    ])
    const machineTenantId = Number(machineData.tenantId)
    if (!Number.isInteger(machineTenantId) || machineTenantId <= 0) throw new Error('Máy Kiosk chưa có mã thương hiệu hợp lệ.')
    if (actor.tenantId && !actor.roles.includes('CUSTOMER') && machineTenantId !== actor.tenantId) {
      throw new Error('Máy Kiosk không thuộc thương hiệu của tài khoản đang đăng nhập.')
    }
    const [productData, slotStockData] = await Promise.all([
      kioskApi.products(machineTenantId),
      kioskApi.slotStock(machineTenantId, targetMachine.id).catch(() => null),
    ])
    const products = new Map(productData.map((product) => [String(product.id), product]))
    const stockBySlot = new Map((slotStockData ?? []).map((stock) => [stock.slotId, stock]))
    const stockChecked = slotStockData !== null
    const linked = slotData.flatMap((slot) => {
      const product = slot.productId ? products.get(slot.productId) : undefined
      return product ? [{ slot, product }] : []
    })
    const kioskItems = await Promise.all(linked.map(async ({ slot, product }) => ({
      slot,
      product,
      pricing: await kioskApi.pricing(machineTenantId, product.id),
      stock: stockBySlot.get(slot.id) ?? null,
      stockChecked,
    })))
    setMachine(machineData); setItems(kioskItems); setBackendOffline(false)
    setSelected((current) => kioskItems.find((item) => item.slot.id === current?.slot.id) || null)
  }, [activeMachineId, selectedTenantId])

  async function switchTenant(nextTenantId: number) {
    if (!principal || busy || screen !== 'catalog') return
    setBusy(true); setError(''); clearKioskCache()
    try {
      await loadCatalog(principal, nextTenantId, null)
    } catch (reason) {
      setError(readableError(reason))
    } finally {
      setBusy(false)
    }
  }

  async function switchMachine(nextMachineId: number) {
    if (!principal || busy || screen !== 'catalog') return
    setBusy(true); setError(''); clearKioskCache()
    try {
      await loadCatalog(principal, selectedTenantId, nextMachineId)
    } catch (reason) {
      setError(readableError(reason))
    } finally {
      setBusy(false)
    }
  }

  useEffect(() => {
    const onUnauthorized = (event: Event) => {
      const detail = (event as CustomEvent<string>).detail
      setPrincipal(null); setMachine(null); setItems([]); setSelected(null)
      setOrder(null); setPayment(null); setDispensing(null); setScreen('catalog')
      setError(detail || 'Phiên đăng nhập Kiosk đã hết hạn hoặc tài khoản bị khóa. Vui lòng đăng nhập lại.')
    }
    window.addEventListener('scentstation:kiosk-unauthorized', onUnauthorized)
    return () => window.removeEventListener('scentstation:kiosk-unauthorized', onUnauthorized)
  }, [])

  useEffect(() => {
    let active = true
    async function restore() {
      if (!authToken.get()) { setLoading(false); return }
      try {
        const actor = await kioskApi.me()
        if (!active) return
        setPrincipal(actor); await loadCatalog(actor)
      } catch (reason) {
        if (reason instanceof ApiError && (reason.status === 401 || reason.status === 403)) authToken.clear()
        if (active) setError(readableError(reason))
      } finally { if (active) setLoading(false) }
    }
    void restore()
    return () => { active = false }
  }, [loadCatalog])

  useEffect(() => {
    if (screen !== 'payment' || !paymentReference || paymentStatus !== 'PENDING') return
    let active = true
    let polling = false
    const poll = async () => {
      if (polling) return
      polling = true
      try {
        const current = await kioskApi.payment(paymentReference)
        if (!active) return
        setPayment(current)
        if (current.status === 'PAID') {
          setError('')
          setScreen('dispensing')
        }
        else if (current.status === 'FAILED') { setError('Thanh toán thất bại. Hệ thống không gửi lệnh xịt.'); setScreen('result') }
        else if (current.status === 'EXPIRED') { setError('Giao dịch đã hết hạn. Hệ thống không gửi lệnh xịt.'); setScreen('result') }
      } catch (reason) { if (active) setError(`Mất kết nối khi kiểm tra thanh toán: ${readableError(reason)}`) }
      finally { polling = false }
    }
    void poll()
    const timer = window.setInterval(() => void poll(), 1500)
    return () => { active = false; window.clearInterval(timer) }
  }, [paymentReference, paymentStatus, screen])

  const startPaymentRef = useRef<() => Promise<void>>(async () => undefined)

  useEffect(() => {
    if (screen !== 'confirm' || !selected || !principal || !machineReady) {
      return
    }
    let active = true
    const timer = window.setTimeout(() => {
      if (!active) return
      setTrialSessionLoading(true)
      setError('')
      void Promise.all([
        kioskApi.createTrialConfirmation({
          machineId: String(selected.slot.machineId),
          slotId: String(selected.slot.id),
          productId: selected.product.id,
          productName: selected.product.name,
          unitPrice: selected.pricing.effectivePrice,
          currency: 'VND',
        }),
        fetchCurrentLanIp(),
      ]).then(([created, lanIp]) => {
        if (active) {
          setTrialSession({
            ...created,
            confirmUrl: rewriteConfirmUrlWithLanIp(created.confirmUrl, lanIp),
          })
        }
      }).catch((reason) => {
        if (active) setError(`Không thể tạo mã QR xác nhận: ${readableError(reason)}`)
      }).finally(() => {
        if (active) setTrialSessionLoading(false)
      })
    }, 0)
    return () => { active = false; window.clearTimeout(timer) }
  }, [screen, selected, principal, machineReady])

  useEffect(() => {
    if (screen !== 'confirm' || !trialSession || trialSession.status !== 'PENDING') return
    let active = true
    let polling = false
    const poll = async () => {
      if (polling) return
      polling = true
      try {
        const latest = await kioskApi.trialConfirmation(trialSession.sessionId)
        if (!active) return
        setTrialSession((current) => ({ ...latest, confirmUrl: current?.confirmUrl || latest.confirmUrl }))
        if (latest.status === 'CONFIRMED') {
          setError('')
          void startPaymentRef.current()
        } else if (latest.status === 'DECLINED') {
          setError('Người dùng đã chọn Không xác nhận dùng thử nước hoa.')
          window.setTimeout(() => {
            if (active) {
              setTrialSession(null)
              setScreen('catalog')
            }
          }, 1800)
        } else if (latest.status === 'EXPIRED') {
          setError('Mã QR xác nhận đã hết hạn. Vui lòng chọn lại mùi hương.')
        }
      } catch {
        /* giữ phiên hiện tại và thử lại ở chu kỳ tiếp theo */
      } finally {
        polling = false
      }
    }
    const timer = window.setInterval(() => void poll(), 800)
    return () => { active = false; window.clearInterval(timer) }
  }, [screen, trialSession])

  useEffect(() => {
    if (screen !== 'dispensing' || !order) return
    let active = true
    let attempts = 0
    const poll = async () => {
      attempts += 1
      try {
        const current = await kioskApi.dispensing(order.id)
        if (!active) return
        setDispensing(current); setError('')
        if (['DISPENSED', 'FAILED', 'UNKNOWN'].includes(current.status)) setScreen('result')
      } catch (reason) {
        if (!active) return
        if (reason instanceof ApiError && reason.status === 404 && attempts < 5) return
        setError(`Không thể nhận kết quả xịt: ${readableError(reason)}`)
        if (attempts >= 10) setScreen('result')
      }
    }
    void poll()
    const timer = window.setInterval(() => void poll(), 2500)
    return () => { active = false; window.clearInterval(timer) }
  }, [order, screen])

  const isItemReady = useCallback((item: KioskItem) => Boolean(
    machineReady
    && item.product.available
    && item.slot.available
    && item.slot.enabled
    && item.slot.status === 'AVAILABLE'
    && !slotStockIssue(item.slot, item.stock, item.stockChecked),
  ), [machineReady])

  const availableCount = useMemo(() => items.filter((item) => isItemReady(item)).length, [items, isItemReady])
  const visibleItems = useMemo(() => {
    const query = catalogQuery.trim().toLocaleLowerCase('vi')
    const filtered = items.filter((item) => {
      const ready = isItemReady(item)
      const searchable = [item.product.name, item.product.fragranceNotes, item.product.description, item.slot.slotCode].filter(Boolean).join(' ').toLocaleLowerCase('vi')
      return (!onlyAvailable || ready) && (!query || searchable.includes(query))
    })
    if (catalogSort === 'price-asc') return [...filtered].sort((a, b) => a.pricing.effectivePrice - b.pricing.effectivePrice)
    if (catalogSort === 'price-desc') return [...filtered].sort((a, b) => b.pricing.effectivePrice - a.pricing.effectivePrice)
    return filtered
  }, [catalogQuery, catalogSort, items, isItemReady, onlyAvailable])

  useEffect(() => {
    if (!principal || screen !== 'catalog') return
    const syncOnFocus = () => {
      if (document.visibilityState === 'hidden') return
      clearKioskCache()
      void loadCatalog(principal).catch(() => undefined)
    }
    window.addEventListener('focus', syncOnFocus)
    document.addEventListener('visibilitychange', syncOnFocus)
    return () => {
      window.removeEventListener('focus', syncOnFocus)
      document.removeEventListener('visibilitychange', syncOnFocus)
    }
  }, [principal, screen, loadCatalog])
  const resumablePayment = Boolean(payment?.status === 'PENDING' && order && selected && String(order.slotId) === String(selected.slot.id))

  async function submitLogin(event: FormEvent) {
    event.preventDefault(); setError(''); setAuthNotice('')
    if (authMode === 'register') {
      if (registerStep === 1) {
        if (!regFullName.trim() || !regEmail.trim()) { setError('Vui lòng nhập đầy đủ họ tên và email.'); return }
        setRegisterStep(2)
        return
      }
      if (password.length < 4) { setError('Mật khẩu phải có ít nhất 4 ký tự.'); return }
      if (password !== regConfirmPassword) { setError('Mật khẩu xác nhận không khớp.'); return }
      setBusy(true)
      try {
        await kioskApi.register({ username: username.trim(), email: regEmail.trim(), password, fullName: regFullName.trim() })
        setAuthNotice('Đăng ký tài khoản khách hàng thành công! Bạn có thể đăng nhập ngay bây giờ.')
        setPassword(''); setRegConfirmPassword(''); setRegisterStep(1); setAuthMode('login')
      } catch (reason) {
        setError(readableError(reason))
      } finally { setBusy(false) }
      return
    }
    setBusy(true)
    try {
      await kioskApi.login(username.trim(), password)
      const actor = await kioskApi.me()
      setPrincipal(actor); await loadCatalog(actor); setPassword('')
    } catch (reason) {
      authToken.clear(); setPrincipal(null); setError(readableError(reason))
    } finally { setBusy(false); setLoading(false) }
  }

  async function refresh() {
    if (!principal) return
    clearKioskCache()
    setBusy(true); setError('')
    try { await loadCatalog(principal) }
    catch (reason) {
      if (reason instanceof ApiError && (reason.status === 0 || reason.status === 408)) setBackendOffline(true)
      setError(readableError(reason))
    } finally { setBusy(false) }
  }

  async function recheckOrderStatus() {
    if (!order || busy) return
    setBusy(true); setError('')
    try {
      const latestOrder = await kioskApi.order(order.id)
      setOrder(latestOrder)
      try {
        const latestDispensing = await kioskApi.dispensing(order.id)
        setDispensing(latestDispensing)
      } catch (dispenseReason) {
        if (!(dispenseReason instanceof ApiError && dispenseReason.status === 404)) {
          setError(`Không thể truy vấn kết quả xịt: ${readableError(dispenseReason)}`)
        }
      }
      if (payment?.reference) {
        try { setPayment(await kioskApi.payment(payment.reference)) } catch { /* giữ payment hiện tại */ }
      }
    } catch (reason) {
      setError(`Không thể kiểm tra lại trạng thái đơn hàng: ${readableError(reason)}`)
    } finally { setBusy(false) }
  }

  async function startPayment() {
    if (!principal || !selected || creatingRef.current) return
    if (backendOffline) {
      setError('Không thể tạo đơn mới khi Kiosk đang mất kết nối với hệ thống. Vui lòng thử làm mới.')
      return
    }
    if (!machineReady) {
      setError('Máy hiện không sẵn sàng để phục vụ lượt xịt. Không thể tạo đơn mới.')
      return
    }
    if (resumablePayment && payment) {
      setBusy(true)
      setError('')
      try {
        const currentPayment = await kioskApi.payment(payment.reference)
        setPayment(currentPayment)
        if (currentPayment.status === 'PAID') {
          setScreen('dispensing')
        } else if (currentPayment.status === 'FAILED' || currentPayment.status === 'EXPIRED') {
          setError(currentPayment.status === 'EXPIRED'
            ? 'Giao dịch đã hết hạn. Vui lòng tạo đơn mới.'
            : 'Thanh toán thất bại. Vui lòng tạo đơn mới.')
          setScreen('result')
        } else {
          setScreen('payment')
        }
      } catch (reason) {
        setError(readableError(reason))
      } finally {
        setBusy(false)
      }
      return
    }
    creatingRef.current = true; setBusy(true); setError('')
    try {
      const reusableOrder = order
        && ['PENDING', 'CONFIRMED'].includes(order.status)
        && String(order.machineId) === String(selected.slot.machineId)
        && String(order.slotId) === String(selected.slot.id)
        && order.items.length === 1
        && order.items[0].productId === selected.product.id
        && order.orderType === 'TRIAL'
        ? order
        : null
      const currentOrder = reusableOrder ? await kioskApi.order(reusableOrder.id) : null
      const created = currentOrder && ['PENDING', 'CONFIRMED'].includes(currentOrder.status)
        ? currentOrder
        : await kioskApi.createOrder({
          customerId: principal.id, tenantId: String(machine?.tenantId ?? principal.tenantId ?? ''), machineId: String(selected.slot.machineId), slotId: String(selected.slot.id),
          orderType: 'TRIAL',
          items: [{ productId: selected.product.id, productName: selected.product.name, unitPrice: selected.pricing.effectivePrice, quantity: 1 }],
        })
      setOrder(created)
      const qr = await kioskApi.createPayment(created.id)
      setPayment(qr)
      if (qr.status === 'PAID') { setError(''); setScreen('dispensing') }
      else if (qr.status === 'FAILED') { setError('Thanh toán thất bại. Hệ thống không gửi lệnh xịt.'); setScreen('result') }
      else if (qr.status === 'EXPIRED') { setError('Giao dịch đã hết hạn. Hệ thống không gửi lệnh xịt.'); setScreen('result') }
      else setScreen('payment')
    } catch (reason) {
      setError(readableError(reason)); await refresh()
    } finally { creatingRef.current = false; setBusy(false) }
  }
  useEffect(() => {
    startPaymentRef.current = startPayment
  })

  const resetTransaction = useCallback(() => {
    clearKioskCache()
    setSelected(null); setOrder(null); setPayment(null); setTrialSession(null); setDispensing(null); setError(''); setResultCountdown(null); setScreen('catalog')
    if (principal) {
      setBusy(true)
      void loadCatalog(principal).catch((reason) => {
        if (reason instanceof ApiError && (reason.status === 0 || reason.status === 408)) setBackendOffline(true)
        setError(readableError(reason))
      }).finally(() => setBusy(false))
    }
  }, [loadCatalog, principal])

  const qrCountdownActive = Boolean(screen === 'payment' && payment?.expiresAt && payment.status === 'PENDING')
  const qrRemainingSeconds = qrCountdownActive && payment?.expiresAt
    ? Math.max(0, Math.ceil((Date.parse(payment.expiresAt) - nowMs) / 1000))
    : null

  useEffect(() => {
    if (!qrCountdownActive) return
    const timer = window.setInterval(() => setNowMs(Date.now()), 1000)
    return () => window.clearInterval(timer)
  }, [qrCountdownActive])

  const autoResetAllowed = screen === 'result' && (
    dispensing?.status === 'DISPENSED'
    || payment?.status === 'FAILED'
    || payment?.status === 'EXPIRED'
  )

  useEffect(() => {
    if (!autoResetAllowed) return
    let seconds = 30
    const timer = window.setInterval(() => {
      seconds -= 1
      if (seconds <= 0) {
        window.clearInterval(timer)
        resetTransaction()
      } else {
        setResultCountdown(seconds)
      }
    }, 1000)
    return () => {
      window.clearInterval(timer)
      setResultCountdown(null)
    }
  }, [autoResetAllowed, resetTransaction])

  const displayResultCountdown = autoResetAllowed ? (resultCountdown ?? 30) : null

  async function logout() {
    setBusy(true)
    try { await kioskApi.logout() } catch { authToken.clear() }
    setPrincipal(null); setMachine(null); setItems([]); setSelected(null); setOrder(null); setPayment(null); setDispensing(null); setError(''); setScreen('catalog'); setBusy(false)
  }

  if (loading) return <main className="center-screen"><div className="spinner"/><p>Đang kết nối ScentStation…</p></main>

  if (!principal) return <main className="login-screen">
    <button
      className="wifi-icon-button wifi-floating-btn"
      type="button"
      title="Cấu hình Wi-Fi & đồng bộ máy phun ESP32"
      aria-label="Cấu hình Wi-Fi cho máy phun"
      onClick={() => setWifiModalOpen(true)}
    >
      <svg aria-hidden="true" viewBox="0 0 24 24"><path d="M5 12.55a11 11 0 0 1 14.08 0M1.42 9a16 16 0 0 1 21.16 0M8.53 16.11a6 6 0 0 1 6.95 0M12 20h.01" /></svg>
    </button>
    <section className="login-card">
      <div className="brand-emblem">S</div><p className="eyebrow">SCENTSTATION · KIOSK</p>
      <h1>{authMode === 'login' ? 'Bắt đầu trải nghiệm hương thơm' : registerStep === 1 ? 'Đăng ký khách hàng (Bước 1/2)' : 'Tạo tài khoản (Bước 2/2)'}</h1>
      <div className="auth-switch" role="tablist" aria-label="Chế độ tài khoản">
        <button type="button" role="tab" aria-selected={authMode === 'login'} className={authMode === 'login' ? 'active' : ''} onClick={() => { setAuthMode('login'); setError('') }}>Đăng nhập</button>
        <button type="button" role="tab" aria-selected={authMode === 'register'} className={authMode === 'register' ? 'active' : ''} onClick={() => { setAuthMode('register'); setRegisterStep(1); setError(''); setAuthNotice('') }}>Đăng ký tài khoản</button>
      </div>
      {authNotice && <div className="pending-payment-note" style={{ margin: '0 0 12px', textAlign: 'left' }}>✓ {authNotice}</div>}
      <form onSubmit={submitLogin}>
        {authMode === 'login' ? (
          <>
            <label>Tên đăng nhập<input autoFocus autoComplete="username" value={username} onChange={(event) => setUsername(event.target.value)} required /></label>
            <label>Mật khẩu<input type="password" autoComplete="current-password" value={password} onChange={(event) => setPassword(event.target.value)} required /></label>
          </>
        ) : registerStep === 1 ? (
          <>
            <label>Họ và tên<input autoFocus maxLength={120} placeholder="Nhập họ tên của bạn" value={regFullName} onChange={(event) => setRegFullName(event.target.value)} required /></label>
            <label>Email<input type="email" maxLength={160} placeholder="email@example.com" value={regEmail} onChange={(event) => setRegEmail(event.target.value)} required /></label>
          </>
        ) : (
          <>
            <p style={{ margin: '0 0 10px', fontSize: 13 }}>Thông tin: <strong>{regFullName}</strong> ({regEmail})</p>
            <label>Tên đăng nhập<input autoFocus minLength={3} maxLength={80} autoComplete="username" value={username} onChange={(event) => setUsername(event.target.value)} required /></label>
            <label>Mật khẩu (tối thiểu 4 ký tự)<input type="password" minLength={4} maxLength={72} autoComplete="new-password" value={password} onChange={(event) => setPassword(event.target.value)} required /></label>
            <label>Xác nhận mật khẩu<input type="password" minLength={4} maxLength={72} autoComplete="new-password" value={regConfirmPassword} onChange={(event) => setRegConfirmPassword(event.target.value)} required /></label>
          </>
        )}
        {error && <div className="error-box" role="alert">{error}</div>}
        <div style={{ display: 'flex', gap: 10 }}>
          {authMode === 'register' && registerStep === 2 && <button type="button" className="secondary" onClick={() => { setRegisterStep(1); setError('') }}>← Quay lại</button>}
          <button className="primary" style={{ flex: 1 }} disabled={busy}>{busy ? 'Đang xử lý…' : authMode === 'login' ? 'Đăng nhập' : registerStep === 1 ? 'Tiếp tục →' : 'Hoàn tất đăng ký'}</button>
        </div>
      </form><small>1 tài khoản dùng chung cho mọi thương hiệu &amp; trạm Kiosk ScentStation</small>
    </section>
    <WifiSetupModal open={wifiModalOpen} onClose={() => setWifiModalOpen(false)} />
  </main>

  const locationNameOf = (locId: string) => locations.find((loc) => loc.locationId === locId)?.name ?? `Khu vực ${locId}`
  const activeTenantName = tenants.find((t) => t.id === selectedTenantId)?.name ?? ''
  const canSwitchBrand = principal.roles.includes('CUSTOMER') && principal.tenantId === null && tenants.length > 1

  return <main className="kiosk-shell">
    <header className="topbar">
      <div className="brand-lockup"><span>S</span><div><strong>SCENTSTATION</strong><small>{activeTenantName ? activeTenantName.toUpperCase() : 'HƯƠNG THƠM CỦA RIÊNG BẠN'}</small></div></div>
      <div className="kiosk-switchers" style={{ display: 'flex', alignItems: 'center', gap: 8, flexWrap: 'wrap' }}>
        {canSwitchBrand && (
          <select
            aria-label="Chọn thương hiệu"
            disabled={busy || screen !== 'catalog'}
            value={selectedTenantId ?? ''}
            onChange={(event) => { const next = Number(event.target.value); if (next > 0) void switchTenant(next) }}
            style={{ padding: '7px 10px', borderRadius: 8, border: '1px solid #d7d2c7', background: '#fff', fontSize: 13, fontWeight: 600 }}
          >
            {tenants.map((tenant) => <option key={tenant.id} value={tenant.id}>{tenant.name}</option>)}
          </select>
        )}
        {availableMachines.length > 0 && (
          <select
            aria-label="Chọn máy Kiosk và địa điểm"
            disabled={busy || screen !== 'catalog'}
            value={activeMachineId ?? ''}
            onChange={(event) => { const next = Number(event.target.value); if (next > 0) void switchMachine(next) }}
            style={{ padding: '7px 10px', borderRadius: 8, border: '1px solid #d7d2c7', background: '#fff', fontSize: 13 }}
          >
            {availableMachines.map((item) => (
              <option key={item.id} value={item.id}>
                {item.name} · {locationNameOf(item.locationId)} ({item.operationalStatus === 'ONLINE' ? 'Trực tuyến' : item.operationalStatus})
              </option>
            ))}
          </select>
        )}
        <div className={`machine-pill ${machineReady ? 'online' : 'offline'}`}><i />{machine ? `${machine.name} · ${machineReady ? 'Sẵn sàng' : 'Chưa sẵn sàng'}` : 'Chưa chọn máy'}</div>
      </div>
      <div className="topbar-actions">
        <button className="logout-button" type="button" onClick={() => void logout()} disabled={busy}><svg aria-hidden="true" viewBox="0 0 24 24"><path d="M10 17l5-5-5-5m5 5H3m9-7h6a2 2 0 0 1 2 2v10a2 2 0 0 1-2 2h-6" /></svg><span>Đăng xuất</span></button>
        <button
          className={`wifi-icon-button ${machineReady ? 'online' : 'offline'}`}
          type="button"
          title="Cấu hình Wi-Fi & đồng bộ máy phun ESP32"
          aria-label="Cấu hình Wi-Fi cho máy phun"
          onClick={() => setWifiModalOpen(true)}
        >
          <svg aria-hidden="true" viewBox="0 0 24 24"><path d="M5 12.55a11 11 0 0 1 14.08 0M1.42 9a16 16 0 0 1 21.16 0M8.53 16.11a6 6 0 0 1 6.95 0M12 20h.01" /></svg>
          <i className="wifi-status-dot" aria-hidden="true" />
        </button>
      </div>
    </header>

    {screen === 'catalog' && <><section className="hero"><div><p className="eyebrow">{machine ? `BỘ SƯU TẬP TẠI ${machine.name.toUpperCase()} · ${locationNameOf(machine.locationId).toUpperCase()}` : 'CHỌN THƯƠNG HIỆU & MÁY KIOSK'}</p><h1>Khám phá dấu ấn hương thơm của riêng bạn</h1><p className="hero-intro">Những tầng hương được tuyển chọn để bạn chạm, cảm nhận và lưu giữ khoảnh khắc đáng nhớ.</p></div><div className="hero-service"><span>TRẢI NGHIỆM 3 BƯỚC</span><ol><li>Chọn mùi hương</li><li>Thanh toán QR</li><li>Nhận lượt xịt</li></ol></div></section>
      {error && <div className="error-banner" role="alert">{error}</div>}{!machine && !error && <div className="warning-banner">Thương hiệu này hiện chưa có máy Kiosk nào. Hãy chọn thương hiệu khác ở thanh phía trên.</div>}{machine && !machineReady && <div className="warning-banner">Máy hiện không sẵn sàng. Không thể tạo đơn hoặc thanh toán cho đến khi máy trực tuyến và hoàn tất kiểm tra kỹ thuật.</div>}
      <section className="catalog-layout">
        <aside className="catalog-sidebar" aria-label="Bộ lọc bộ sưu tập">
          <div className="catalog-sidebar-heading"><p className="eyebrow">TRẢI NGHIỆM TẠI TRẠM</p><h2>Thử hương đúng cách</h2><p>Khám phá các mùi hương đang có tại trạm và chọn trải nghiệm phù hợp với bạn.</p></div>
          <label className="availability-filter"><input type="checkbox" checked={onlyAvailable} onChange={(event) => setOnlyAvailable(event.target.checked)} /><span><strong>Chỉ hiện mùi sẵn sàng</strong><small>{availableCount} đầu phun có thể sử dụng</small></span></label>
          <div className="concierge-note"><span>✦</span><div><strong>Cách thức thử hương</strong><p>Đặt cổ tay cách đầu phun 10–15 cm và chờ vài giây để tầng hương mở ra tự nhiên.</p></div></div>
        </aside>
        <div className="catalog-main">
          <div className="catalog-toolbar">
            <label className="catalog-search"><svg aria-hidden="true" viewBox="0 0 24 24"><circle cx="11" cy="11" r="7"/><path d="m20 20-4-4"/></svg><input value={catalogQuery} onChange={(event) => setCatalogQuery(event.target.value)} placeholder="Tìm theo tên hoặc nhóm hương…" /></label>
            <div className="catalog-toolbar-actions"><span><strong>{visibleItems.length}</strong> lựa chọn</span><select aria-label="Sắp xếp sản phẩm" value={catalogSort} onChange={(event) => setCatalogSort(event.target.value as typeof catalogSort)}><option value="featured">Nổi bật</option><option value="price-asc">Phí thấp đến cao</option><option value="price-desc">Phí cao đến thấp</option></select></div>
          </div>
          <section className="product-grid">{visibleItems.map((item) => {
        const index = items.findIndex((candidate) => candidate.slot.id === item.slot.id)
        const ready = isItemReady(item)
        const effectiveDose = slotEffectiveDose(item.slot, item.stock)
        const estimatedSprays = slotEstimatedSprays(item.slot, item.stock)
        const unavailableReason = availabilityText(item.slot, Boolean(machineReady), item.product, machine, item.stock, item.stockChecked)
        return <article className={`product-card ${ready ? '' : 'unavailable'}`} key={item.slot.id}>
          <div className="product-image">
            {item.product.imageUrl ? <img src={item.product.imageUrl} alt={item.product.name} /> : <div className="bottle-art">S.</div>}
            <span className="slot-number">Đầu phun {index + 1}</span>
            <span className="dose-badge">1 lượt · {effectiveDose} ml</span>
          </div>
          <div className="product-copy">
            <p className="eyebrow product-code">
              {item.slot.slotCode}
              {item.stock
                ? ` · Còn ${Number(item.stock.currentQuantity)} / ${Number(item.stock.initialQuantity)} ml (~${estimatedSprays ?? 0} lượt)`
                : item.stockChecked ? ' · Chưa lắp chai' : ''}
            </p>
            <h2 className="product-name" title={item.product.name}>{item.product.name}</h2>
            <p className="product-description">{item.product.fragranceNotes || item.product.description || 'Thông tin hương thơm đang được cập nhật.'}</p>
            {item.pricing.promotionApplied && <div className="promotion">{item.pricing.campaignName || 'Ưu đãi đang áp dụng'}</div>}
            {!ready && <div className="availability-note" role="status">{unavailableReason}</div>}
            <div className="card-footer">
              <div className={`card-price ${item.pricing.promotionApplied ? 'has-promo' : ''}`}>
                <small>Phí trải nghiệm</small>
                <div className="card-price-values">
                  {item.pricing.promotionApplied && (
                    <span className="card-price-old">
                      <del>{money(item.pricing.defaultPrice)}</del>
                      {item.pricing.defaultPrice > item.pricing.effectivePrice && (
                        <em className="discount-badge">
                          -{Math.round(((item.pricing.defaultPrice - item.pricing.effectivePrice) / item.pricing.defaultPrice) * 100)}%
                        </em>
                      )}
                    </span>
                  )}
                  <strong className={item.pricing.promotionApplied ? 'discounted' : ''}>{money(item.pricing.effectivePrice)}</strong>
                </div>
              </div>
              <div className="card-buttons">
                <button className="primary" disabled={!ready} title={!ready ? unavailableReason : 'Bắt đầu lượt thử hương'} onClick={() => { setSelected(item); setError(''); setScreen('confirm') }}>{ready ? 'Thử hương' : 'Chưa thể thử'}</button>
              </div>
            </div>
          </div>
        </article>
      })}{!visibleItems.length && <div className="empty-state"><h2>{items.length ? 'Không tìm thấy mùi hương phù hợp' : 'Chưa có sản phẩm tại máy này'}</h2><p>{items.length ? 'Hãy thay đổi từ khóa hoặc bỏ bộ lọc khả dụng để xem thêm lựa chọn.' : 'Backend không trả về slot nào có sản phẩm hợp lệ. Kiosk không dùng dữ liệu thay thế.'}</p></div>}</section>
        </div>
      </section>
    </>}

    {screen === 'confirm' && selected && <section className="flow-card">
      <div className="flow-progress" aria-label="Tiến trình trải nghiệm"><span className="active">1. Xác nhận</span><span>2. Thanh toán QR</span><span>3. Xịt hương</span></div>
      <p className="step">BƯỚC 1 / 3 · XÁC NHẬN DÙNG THỬ QUA ĐIỆN THOẠI</p>
      <h1 className="flow-title">Quét mã QR để xác nhận dùng thử</h1>
      <div className="flow-product-summary">
        {selected.product.imageUrl ? <img src={selected.product.imageUrl} alt={selected.product.name} /> : <div className="flow-product-placeholder">S.</div>}
        <div className="flow-product-copy">
          <p className="eyebrow">{selected.slot.slotCode}</p>
          <h2>{selected.product.name}</h2>
          {selected.product.fragranceNotes && <p><strong>Nhóm hương:</strong> {selected.product.fragranceNotes}</p>}
          <p>{selected.product.description || (selected.product.fragranceNotes ? '' : 'Thông tin hương thơm đang được cập nhật.')}</p>
        </div>
      </div>
      <div className="sample-dose"><span className="sample-icon">✦</span><div><small>Lượng thử đã hiệu chuẩn</small><strong>1 lượt xịt · {selected.slot.doseMl ?? 0.12} ml</strong><p>Phí trải nghiệm: <strong>{money(selected.pricing.effectivePrice)}</strong></p></div><span className="selected-mark">Đã chọn</span></div>
      <div className="qr-grid" style={{ gridTemplateColumns: '1fr', maxWidth: 380, margin: '1rem auto' }}>
        <article className="qr-card">
          <h2>Quét mã QR bằng điện thoại</h2>
          <div className="qr-wrap" aria-label="QR xác nhận dùng thử trên điện thoại">
            {trialSessionLoading ? <div className="spinner" /> : trialSession ? <QRCodeSVG value={trialSession.confirmUrl} size={220} level="M" title="Quét để mở Mock Payment trên điện thoại" /> : null}
          </div>
          {trialSession && <a className="payment-root-url" href={trialSession.confirmUrl} target="_blank" rel="noreferrer">{trialSession.confirmUrl}</a>}
          <p>Sau khi chọn <strong>Có</strong> trên điện thoại, máy tính sẽ tự động chuyển sang mã QR đơn hàng.</p>
        </article>
      </div>
      <div className="payment-status status-pending" role="status">
        <div className="spinner" />
        <span>{trialSession?.status === 'CONFIRMED' ? 'Đã xác nhận! Đang chuyển sang QR đơn hàng…' : trialSession?.status === 'DECLINED' ? 'Người dùng đã chọn Không.' : 'Đang chờ bạn xác nhận trên điện thoại…'}</span>
      </div>
      {error && <div className="error-box" role="alert">{error}</div>}
      <div className="flow-actions"><button className="secondary" onClick={() => { setTrialSession(null); setScreen('catalog') }} disabled={busy}>Quay lại</button><button className="primary large" onClick={() => void startPayment()} disabled={busy}>{busy ? 'Đang tạo đơn…' : resumablePayment ? 'Tiếp tục thanh toán' : 'Chuyển sang QR đơn hàng'}</button></div>
    </section>}

    {screen === 'payment' && payment && <section className="flow-card payment-card">
      <div className="flow-progress" aria-label="Tiến trình trải nghiệm"><span className="done">✓ 1. Xác nhận</span><span className="active">2. Thanh toán QR</span><span>3. Xịt hương</span></div>
      <p className="step">BƯỚC 2 / 3 · QUÉT QR ĐƠN HÀNG ĐỂ THANH TOÁN</p>
      <h1 className="flow-title">Đưa camera điện thoại vào mã QR đơn hàng</h1>
      <div className="flow-product-summary payment-product-summary">
        {selected?.product.imageUrl ? <img src={selected.product.imageUrl} alt={selected.product.name} /> : <div className="flow-product-placeholder">S.</div>}
        <div className="flow-product-copy">
          <p className="eyebrow">{selected?.slot.slotCode || 'ĐƠN HÀNG'}</p>
          <h2>{order?.items[0]?.productName || selected?.product.name || `Đơn hàng #${payment.orderId}`}</h2>
          <p>Đơn hàng #{payment.orderId}</p>
        </div>
      </div>
      {paymentQrDataValid ? <div className="qr-grid" style={{ gridTemplateColumns: '1fr', maxWidth: 380, margin: '1rem auto' }}>
        <article className="qr-card">
          <h2>Mã QR thanh toán đơn hàng</h2>
          <div className="qr-wrap" aria-label="QR dữ liệu thanh toán riêng của đơn hàng">
            <QRCodeSVG value={payment.qrPayload} size={250} level="M" title="QR dữ liệu thanh toán của đơn hàng" />
            <span className="pulse-dot" aria-hidden="true"/>
          </div>
          <p>Quét trực tiếp bằng camera trên trang Mock Payment của điện thoại để xem chi tiết đơn và xác nhận phun.</p>
        </article>
      </div> : <p className="error-box" role="alert">Dữ liệu QR thanh toán không hợp lệ. Vui lòng tải lại giao dịch.</p>}
      <strong className="payment-amount">{money(payment.amount, payment.currency)}</strong>
      <div className="payment-details">
        <p><span>Mã giao dịch</span><code>{payment.reference}</code></p>
        <p><span>Hết hạn lúc</span><strong>{new Date(payment.expiresAt).toLocaleTimeString('vi-VN')}{qrRemainingSeconds !== null ? ` (còn ${formatCountdown(qrRemainingSeconds)})` : ''}</strong></p>
      </div>
      <small className="payment-hint">QR thứ nhất mở trang Mock Payment. QR thứ hai chỉ chứa dữ liệu định danh riêng của giao dịch.</small>
      <div className={`payment-status status-${payment.status.toLowerCase()}`} role="status">
        {payment.status === 'PENDING' && <div className="spinner"/>}
        <span>{payment.status === 'PENDING' ? 'Đang chờ backend xác nhận thanh toán…' : payment.status === 'PAID' ? 'Thanh toán thành công' : payment.status === 'FAILED' ? 'Thanh toán thất bại' : 'Giao dịch đã hết hạn'}</span>
      </div>
      {error && <div className="error-box" role="alert">{error}</div>}
      <div className="flow-actions payment-actions">
        <button className="secondary large" onClick={() => { setError(''); setScreen('confirm') }}>← Quay lại xác nhận</button>
        {payment.status === 'PENDING' && <button className="secondary large" onClick={resetTransaction}>Hủy & chọn mùi khác</button>}
      </div>
      <small className="payment-hint">Mã QR vẫn có hiệu lực đến thời gian hết hạn. Khi quay lại, Kiosk sẽ dừng kiểm tra tạm thời và không tạo thêm đơn mới.</small>
    </section>}

    {screen === 'dispensing' && <section className="flow-card dispensing-card"><div className="flow-progress" aria-label="Tiến trình trải nghiệm"><span className="done">✓ 1. Xác nhận</span><span className="done">✓ 2. Thanh toán</span><span className="active">3. Xịt hương</span></div><p className="step">BƯỚC 3 / 3 · XỊT NƯỚC HOA</p><div className="spray-animation">✦</div><h1>Thanh toán đã được xác nhận</h1><p>Backend đang gửi lệnh hợp lệ đến {selected?.slot.slotCode}. Vui lòng đưa cổ tay đến vị trí đầu phun.</p><div className="waiting"><div className="spinner"/>{dispensingStatusText(dispensing?.status)}</div>{error && <div className="error-box">{error}</div>}</section>}

    {screen === 'result' && (() => {
      const dispensed = dispensing?.status === 'DISPENSED'
      const needsManualReview = Boolean(payment?.status === 'PAID' && !dispensed && (dispensing?.status === 'UNKNOWN' || dispensing?.manualReviewRequired || order?.manualReviewRequired || !dispensing))
      const canRecheck = Boolean(order && payment?.status === 'PAID' && !dispensed)
      return <section className={`flow-card result-card ${dispensed ? 'success' : 'failure'}`}>
        <div className="result-icon">{dispensed ? '✓' : '!'}</div>
        <p className="step">{needsManualReview ? 'CẦN KIỂM TRA · ĐANG ĐỐI SOÁT' : 'KẾT QUẢ GIAO DỊCH'}</p>
        <h1>{dispensed ? 'Bạn có thích mùi hương này?' : payment?.status === 'FAILED' ? 'Thanh toán thất bại' : payment?.status === 'EXPIRED' ? 'Giao dịch đã hết hạn' : needsManualReview ? 'Thanh toán thành công · Chưa xác nhận phun' : 'Chưa thể hoàn tất lượt xịt'}</h1>
        <p>{dispensing?.manualReviewReason || order?.manualReviewReason || error || (dispensed ? 'Lượt thử đã hoàn tất. Bạn có thể tiếp tục khám phá mùi khác.' : dispensing?.status === 'FAILED' ? 'Máy báo lỗi khi thực hiện lệnh xịt. Vui lòng cung cấp mã giao dịch cho nhân viên hỗ trợ để được kiểm tra và hoàn tiền.' : 'Hệ thống chưa nhận được xác nhận phun từ máy. Không tự gửi lại lệnh phun để tránh phun trùng — bạn có thể kiểm tra lại trạng thái hoặc liên hệ quầy hỗ trợ kèm mã giao dịch bên dưới.')}</p>
        {order && <div className="receipt"><span>Đơn hàng #{order.id}</span><span>{payment?.reference}</span><strong>{money(order.totalAmount, order.currency)}</strong></div>}
        {displayResultCountdown !== null && <small className="payment-hint">Tự động quay về màn hình chính sau {displayResultCountdown} giây.</small>}
        <div className="flow-actions">
          {canRecheck && <button className="secondary large" disabled={busy} onClick={() => void recheckOrderStatus()}>{busy ? 'Đang kiểm tra…' : 'Kiểm tra lại trạng thái đơn'}</button>}
          <button className="primary large" disabled={busy} onClick={resetTransaction}>{dispensed ? 'Khám phá mùi khác' : 'Bắt đầu lượt mới'}</button>
        </div>
      </section>
    })()}

    <WifiSetupModal open={wifiModalOpen} onClose={() => setWifiModalOpen(false)} onSynced={() => { void refresh() }} />
  </main>
}

export default App
