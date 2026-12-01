// Local request coordination only. Account authority remains with the caller.
export function createReconciliationGate() {
  let active = false
  let sequence = 0
  let read: number | null = null
  let write: number | null = null
  let queued = false

  function reset() {
    active = false
    read = null
    write = null
    queued = false
  }

  function activate() {
    reset()
    active = true
  }

  function isWriteCurrent(ticket: number) {
    return active && write === ticket
  }

  function beginRead(action?: number) {
    if (!active) return null
    if (action !== undefined && !isWriteCurrent(action)) return null
    if (write !== null && action === undefined) {
      queued = true
      return null
    }
    read = ++sequence
    return read
  }

  function isReadCurrent(ticket: number) {
    return active && read === ticket
  }

  function beginWrite() {
    if (!active || write !== null) return null
    read = null
    queued = false
    write = ++sequence
    return write
  }

  function release(ticket: number) {
    if (!isWriteCurrent(ticket)) return false
    write = null
    queued = false
    return true
  }

  async function reconcileAfterWrite(
    ticket: number,
    current: () => boolean,
    refresh: (action: number) => Promise<void>,
  ) {
    while (isWriteCurrent(ticket) && current()) {
      queued = false
      await refresh(ticket)
      if (!isWriteCurrent(ticket) || !queued) break
    }
  }

  return { activate, reset, beginRead, isReadCurrent, beginWrite,
    isWriteCurrent, release, reconcileAfterWrite }
}
