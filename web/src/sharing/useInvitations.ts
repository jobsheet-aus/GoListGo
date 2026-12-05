import { feedback, type FeedbackMessage } from '../feedback'
import { useCallback, useEffect, useState } from 'react'
import { createReconciliationGate } from './reconciliationGate'
import { getPendingInvitations, resolveInvitation } from './invitations'
import type { InvitationAction, PendingInvitation } from './invitations'

type InvitationAccountScope = {
  accountId: string | null
  accountEpoch: number
  accountRevision: number
  getAccountGeneration: () => number
  isCurrentAccount: (account: string, generation: number) => boolean
  loadOnlineLists: (account: string) => Promise<void>
}

type InvitationState = {
  epoch: number
  invitations: PendingInvitation[]
  loading: boolean
  loaded: boolean
  loadError: string
  actionError: FeedbackMessage | null
  busy: boolean
}

function emptyState(epoch: number): InvitationState {
  return { epoch, invitations: [], loading: true, loaded: false,
    loadError: '', actionError: null, busy: false }
}

export function useInvitations({
  accountId, accountEpoch, accountRevision, getAccountGeneration, isCurrentAccount, loadOnlineLists,
}: InvitationAccountScope) {
  const [state, setState] = useState(() => emptyState(accountEpoch))
  const [gate] = useState(createReconciliationGate)

  const update = useCallback((patch: Partial<InvitationState>) => {
    setState(previous => ({
      ...(previous.epoch === accountEpoch ? previous : emptyState(accountEpoch)),
      ...patch,
    }))
  }, [accountEpoch])

  const refresh = useCallback(async (action?: number) => {
    if (!accountId) return
    const generation = getAccountGeneration()
    if (!isCurrentAccount(accountId, generation)) return
    const request = gate.beginRead(action)
    if (request === null) return
    const current = () => gate.isReadCurrent(request) && isCurrentAccount(accountId, generation)
    update({ loading: true, loadError: '' })
    try {
      const invitations = await getPendingInvitations()
      if (current()) update({ invitations, loaded: true })
    } catch {
      if (current()) update({ loaded: false, loadError: 'Could not load invitations' })
    } finally {
      if (current()) update({ loading: false })
    }
  }, [accountId, gate, getAccountGeneration, isCurrentAccount, update])

  useEffect(() => {
    gate.activate()
    return gate.reset
  }, [accountId, accountEpoch, gate])

  useEffect(() => {
    const timer = window.setTimeout(() => {
      void refresh()
    }, 0)

    return () => window.clearTimeout(timer)
  }, [refresh, accountRevision])

  // Never render data belonging to a previous authenticated account lifecycle.
  const visible = accountId && state.epoch === accountEpoch ? state : emptyState(accountEpoch)

  async function act(id: string, action: InvitationAction): Promise<boolean> {
    if (!accountId || !visible.loaded || visible.loading) return false
    const generation = getAccountGeneration()
    if (!isCurrentAccount(accountId, generation)) return false
    const invitation = visible.invitations.find(entry => entry.id === id)
    if (!invitation) return false
    const ticket = gate.beginWrite()
    if (ticket === null) return false
    const current = () => gate.isWriteCurrent(ticket) && isCurrentAccount(accountId, generation)
    update({ busy: true, actionError: null })
    let succeeded = false
    try {
      await resolveInvitation(id, action)
      succeeded = true
      if (current()) update({ invitations: visible.invitations.filter(entry =>
        entry.id !== id && (action !== 'block' || entry.invited_by !== invitation.invited_by)) })
    } catch {
      if (current()) update({ actionError: feedback({
        accept: 'Could not accept invitation',
        decline: 'Could not decline invitation',
        block: 'Could not block sender',
      }[action], 'error') })
    } finally {
      if (current()) {
        if (action === 'accept') {
          try {
            await loadOnlineLists(accountId)
          } catch {
            if (current()) update({ actionError: succeeded
              ? feedback('Invitation accepted, but could not refresh lists', 'warning')
              : feedback('Could not verify invitation outcome', 'error') })
          }
        }
        // Reconcile after the write, including any signals received during refresh.
        await gate.reconcileAfterWrite(ticket, current, refresh)
      }
      const stillCurrent = current()
      if (gate.release(ticket) && stillCurrent) update({ busy: false })
      succeeded = succeeded && stillCurrent
    }
    return succeeded
  }

  return { ...visible, refresh: () => refresh(), act }
}
