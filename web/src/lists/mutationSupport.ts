export function normaliseQuantity(value: string): number {
  const text = value.trim()
  const quantity = /^[+-]?\d+$/.test(text) ? Number(text) : Number.NaN
  return Number.isInteger(quantity) && quantity >= -2147483648 && quantity <= 2147483647
    ? Math.max(quantity, 1) : 1
}

// Tickets are scoped to the current view, not to an individual refresh.
export function createMutationGate() {
  let pending: symbol | null = null
  const outstanding = new Set<symbol>()
  return {
    acquire() {
      if (pending !== null) return null
      pending = Symbol()
      outstanding.add(pending)
      return pending
    },
    isBusy: () => pending !== null,
    hasOutstanding: () => outstanding.size > 0,
    isCurrent: (ticket: symbol) => pending === ticket,
    invalidate() { pending = null },
    release(ticket: symbol) {
      outstanding.delete(ticket)
      if (pending !== ticket) return false
      pending = null
      return true
    },
  }
}
