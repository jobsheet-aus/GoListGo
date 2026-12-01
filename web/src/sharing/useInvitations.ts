import { useCallback, useEffect, useRef, useState } from 'react'
import { getPendingInvitations, resolveInvitation } from './invitations'
import type { InvitationAction, PendingInvitation } from './invitations'

export type InvitationAccountScope = {
  accountId: string
  getAccountGeneration: () => number
  isCurrentAccount: (account: string, generation: number) => boolean
  loadOnlineLists: (account: string) => Promise<void>
}

export function useInvitations({
  accountId, getAccountGeneration, isCurrentAccount, loadOnlineLists,
}: InvitationAccountScope) {
  const [invitations, setInvitations] = useState<PendingInvitation[]>([])
  const [loading, setLoading] = useState(true)
  const [loaded, setLoaded] = useState(false)
  const [loadError, setLoadError] = useState('')
  const [actionError, setActionError] = useState('')
  const [busy, setBusy] = useState(false)
  const lifecycle = useRef(0)
  const active = useRef(false)
  const discovery = useRef(0)
  const actionPending = useRef(false)

  const refresh = useCallback(async () => {
    const generation = getAccountGeneration()
    const life = lifecycle.current
    const request = ++discovery.current
    const current = () => active.current && life === lifecycle.current &&
      request === discovery.current && isCurrentAccount(accountId, generation)
    if (!current()) return
    setLoading(true)
    setLoadError('')
    try {
      const result = await getPendingInvitations()
      if (current()) {
        setInvitations(result)
        setLoaded(true)
      }
    } catch {
      if (current()) {
        setLoaded(false)
        setLoadError('Could not load invitations')
      }
    } finally {
      if (current()) setLoading(false)
    }
  }, [accountId, getAccountGeneration, isCurrentAccount])

  useEffect(() => {
    active.current = true
    const reconcile = () => { void refresh() }
    const onVisibility = () => {
      if (document.visibilityState === 'visible') reconcile()
    }
    reconcile()
    document.addEventListener('visibilitychange', onVisibility)
    window.addEventListener('online', reconcile)
    return () => {
      active.current = false
      lifecycle.current += 1
      discovery.current += 1
      actionPending.current = false
      document.removeEventListener('visibilitychange', onVisibility)
      window.removeEventListener('online', reconcile)
    }
  }, [refresh])

  async function act(id: string, action: InvitationAction): Promise<boolean> {
    const generation = getAccountGeneration()
    const life = lifecycle.current
    const current = () => active.current && life === lifecycle.current &&
      isCurrentAccount(accountId, generation)
    if (!current() || actionPending.current) return false
    actionPending.current = true
    discovery.current += 1
    setBusy(true)
    setActionError('')
    let succeeded = false
    try {
      await resolveInvitation(id, action)
      succeeded = true
      if (!current()) return false
      // Remove only the resolved invitation, or all invitations from a blocked sender.
      setInvitations(previous => {
        const sender = previous.find(invitation => invitation.id === id)?.invited_by
        return previous.filter(invitation => invitation.id !== id &&
          (action !== 'block' || invitation.invited_by !== sender))
      })
    } catch {
      if (current()) setActionError({
        accept: 'Could not accept invitation',
        decline: 'Could not decline invitation',
        block: 'Could not block sender',
      }[action])
    } finally {
      if (current()) {
        // Reconcile even if the response was lost; the server may have committed.
        await refresh()
        if (current() && action === 'accept') {
          try {
            await loadOnlineLists(accountId)
          } catch {
            if (current()) setActionError(succeeded
              ? 'Invitation accepted, but could not refresh lists'
              : 'Could not verify invitation outcome')
          }
        }
        if (current()) {
          actionPending.current = false
          setBusy(false)
        }
      }
    }
    return succeeded && current()
  }

  return { invitations, loading, loaded, loadError, actionError, busy, refresh, act }
}
