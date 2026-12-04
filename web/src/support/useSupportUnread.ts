import { useCallback, useEffect, useRef, useState } from 'react'
import { getSupportUnreadCounts } from './supportApi'
import type { SupportUnreadCounts } from './supportApi'

const REFRESH_INTERVAL_MS = 60_000

const emptyCounts: SupportUnreadCounts = {
  personal: 0,
  staff: 0,
}

export function useSupportUnread(
  accountId: string | null,
  accountEpoch: number,
  getAccountGeneration: () => number,
  isCurrentAccount: (account: string, generation: number) => boolean,
) {
  const [snapshot, setSnapshot] = useState<{
    accountId: string
    accountEpoch: number
    counts: SupportUnreadCounts
  } | null>(null)

  const requestSequence = useRef(0)
  const [refreshCycle, setRefreshCycle] = useState(0)

  const refresh = useCallback(async () => {
    if (!accountId) return

    const generation = getAccountGeneration()
    const request = ++requestSequence.current

    const current = () =>
      requestSequence.current === request &&
      isCurrentAccount(accountId, generation)

    if (!current()) return

    try {
      const counts = await getSupportUnreadCounts()

      if (current()) {
        setSnapshot({
          accountId,
          accountEpoch,
          counts,
        })
      }
    } catch {
      if (current()) setSnapshot(null)
    }
  }, [
    accountId,
    accountEpoch,
    getAccountGeneration,
    isCurrentAccount,
  ])

  useEffect(() => {
    if (!accountId) return

    const refreshVisible = () => {
      if (document.visibilityState === 'visible') {
        setRefreshCycle(previous => previous + 1)
        void refresh()
      }
    }

    const initial = window.setTimeout(refreshVisible, 0)

    const interval = window.setInterval(
      refreshVisible,
      REFRESH_INTERVAL_MS,
    )

    document.addEventListener('visibilitychange', refreshVisible)
    window.addEventListener('online', refreshVisible)

    return () => {
      requestSequence.current += 1
      window.clearTimeout(initial)
      window.clearInterval(interval)
      document.removeEventListener('visibilitychange', refreshVisible)
      window.removeEventListener('online', refreshVisible)
    }
  }, [accountId, refresh])

  const counts =
    snapshot &&
    snapshot.accountId === accountId &&
    snapshot.accountEpoch === accountEpoch
      ? snapshot.counts
      : emptyCounts

  return {
    counts,
    total: counts.personal + counts.staff,
    refreshCycle,
    refresh,
  }
}