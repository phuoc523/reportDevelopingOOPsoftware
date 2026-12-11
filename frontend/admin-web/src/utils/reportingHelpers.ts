import type { Order, Payment } from '../api/types'

export type DashboardPeriod = 'day' | 'week' | 'month'
export type ReportRow = Record<string, unknown>

export const TRANSACTION_STATUS_LABELS: Record<string, string> = {
  PENDING: 'Đang chờ',
  PAID: 'Đã thanh toán',
  FAILED: 'Thất bại',
  EXPIRED: 'Hết hạn',
  REFUNDED: 'Đã hoàn tiền',
}

export function formatCurrency(value: number): string {
  return new Intl.NumberFormat('vi-VN').format(value)
}

function formatIsoDate(date: Date): string {
  const year = date.getFullYear()
  const month = String(date.getMonth() + 1).padStart(2, '0')
  const day = String(date.getDate()).padStart(2, '0')
  return `${year}-${month}-${day}`
}

export function periodRange(period: DashboardPeriod) {
  const now = new Date()
  const year = now.getFullYear()
  const month = now.getMonth()
  const day = now.getDate()

  if (period === 'day') {
    const start = new Date(year, month, day, 0, 0, 0, 0)
    const end = new Date(year, month, day, 23, 59, 59, 999)
    return { start, end, startDate: formatIsoDate(start), endDate: formatIsoDate(end) }
  }

  if (period === 'week') {
    const mondayOffset = (now.getDay() + 6) % 7
    const start = new Date(year, month, day - mondayOffset, 0, 0, 0, 0)
    const end = new Date(year, month, day - mondayOffset + 6, 23, 59, 59, 999)
    return { start, end, startDate: formatIsoDate(start), endDate: formatIsoDate(end) }
  }

  const start = new Date(year, month, 1, 0, 0, 0, 0)
  const end = new Date(year, month + 1, 0, 23, 59, 59, 999)
  return { start, end, startDate: formatIsoDate(start), endDate: formatIsoDate(end) }
}

export function transactionSummaryForTenant(
  payments: Payment[],
  orders: Order[],
  tenantId: number | undefined,
  period: DashboardPeriod,
) {
  const { start, end } = periodRange(period)
  const tenantOrderIds = new Set(
    orders
      .filter((order) => tenantId === undefined || String(order.tenantId) === String(tenantId))
      .map((order) => order.id),
  )

  const scoped = payments.filter((payment) => {
    const createdAt = new Date(payment.createdAt)
    return tenantOrderIds.has(payment.orderId) && createdAt >= start && createdAt <= end
  })

  const countStatus = (status: string) =>
    scoped.filter((payment) => payment.status.toUpperCase() === status).length

  return {
    totalTransactions: scoped.length,
    successfulTransactions: countStatus('PAID'),
    pendingTransactions: countStatus('PENDING'),
    failedTransactions: countStatus('FAILED'),
    expiredTransactions: countStatus('EXPIRED'),
    refundedTransactions: countStatus('REFUNDED'),
  }
}

function readNumber(obj: ReportRow | null | undefined, key: string): number {
  return Number(obj?.[key] ?? 0)
}

function readArray(obj: ReportRow | null | undefined, key: string): unknown[] {
  return Array.isArray(obj?.[key]) ? (obj[key] as unknown[]) : []
}

function roundTo(value: number, decimals: number): number {
  const factor = 10 ** decimals
  return Math.round(value * factor) / factor
}

export function aggregateOperationalReports(
  reports: ReportRow[],
  startDate: string,
  endDate: string,
): ReportRow | null {
  if (!reports.length) return null
  if (reports.length === 1) return reports[0]

  let totalSprays = 0
  let customerOk = 0
  let diagOk = 0
  let failedSprays = 0
  let unconfirmed = 0
  let paidNoSpray = 0
  const unpaidIds: string[] = []

  let totalRemaining = 0
  let refills = 0
  let replacements = 0
  let adjustments = 0
  const refillCandidates: unknown[] = []
  const abnormalConsumptions: unknown[] = []

  let overdueTickets = 0
  let ackSum = 0
  let ackCount = 0
  let resSum = 0
  let resCount = 0
  let downtime = 0
  let alertDowntime = 0

  for (const report of reports) {
    const sprays = (report.sprays ?? {}) as ReportRow
    totalSprays += readNumber(sprays, 'total')
    customerOk += readNumber(sprays, 'customerSuccessful')
    diagOk += readNumber(sprays, 'diagnosticSuccessful')
    failedSprays += readNumber(sprays, 'failed')
    unconfirmed += readNumber(sprays, 'unconfirmed')
    paidNoSpray += readNumber(sprays, 'paidWithoutSprayConfirmation')
    unpaidIds.push(...(readArray(sprays, 'paidOrderIdsWithoutSprayConfirmation') as string[]))

    const inventory = (report.inventory ?? {}) as ReportRow
    totalRemaining += readNumber(inventory, 'totalRemaining')
    refills += readNumber(inventory, 'refills')
    replacements += readNumber(inventory, 'replacements')
    adjustments += readNumber(inventory, 'adjustments')
    refillCandidates.push(...readArray(inventory, 'refillCandidates'))
    abnormalConsumptions.push(...readArray(inventory, 'abnormalConsumptions'))

    const incidents = (report.incidents ?? {}) as ReportRow
    overdueTickets += readNumber(incidents, 'overdueMaintenanceTickets')
    downtime += readNumber(incidents, 'downtimeHours')
    alertDowntime += readNumber(incidents, 'alertDowntimeHours')

    const ackHours = readNumber(incidents, 'averageAcknowledgeHours')
    if (ackHours > 0) {
      ackSum += ackHours
      ackCount += 1
    }

    const resolutionHours = readNumber(incidents, 'averageAlertResolutionHours')
    if (resolutionHours > 0) {
      resSum += resolutionHours
      resCount += 1
    }
  }

  const successfulTotal = customerOk + diagOk

  return {
    startDate,
    endDate,
    sprays: {
      total: totalSprays,
      customerSuccessful: customerOk,
      diagnosticSuccessful: diagOk,
      failed: failedSprays,
      unconfirmed,
      paidWithoutSprayConfirmation: paidNoSpray,
      paidOrderIdsWithoutSprayConfirmation: unpaidIds,
      successRate: totalSprays > 0 ? roundTo((successfulTotal * 100) / totalSprays, 1) : 0,
    },
    inventory: {
      totalRemaining: roundTo(totalRemaining, 2),
      refills,
      replacements,
      adjustments,
      refillCandidates,
      abnormalConsumptions,
    },
    incidents: {
      overdueMaintenanceTickets: overdueTickets,
      averageAcknowledgeHours: ackCount ? roundTo(ackSum / ackCount, 1) : 0,
      averageAlertResolutionHours: resCount ? roundTo(resSum / resCount, 1) : 0,
      downtimeHours: roundTo(downtime, 1),
      alertDowntimeHours: roundTo(alertDowntime, 1),
    },
  }
}
