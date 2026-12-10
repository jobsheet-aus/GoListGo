import { feedback, type FeedbackMessage } from '../feedback'
import { useCallback, useEffect, useRef, useState } from 'react'
import { useAuth } from '../auth/useAuth'
import { browserClientInstanceId, supabase } from '../lib/supabase'
import { isCurrentRequest, isWithdrawnSnapshot } from '../accessReconciliation'
import type { OnlineList, ListSyncSnapshot } from './types'

// Compose auth with list reconciliation so account changes invalidate data
// synchronously, before the authenticated session is published.
export function useOnlineLists(
  onCloseList: () => void,
  onResetAccountUi: () => void,
  setMessage: (message: FeedbackMessage | null) => void,
) {
  const [onlineLists, setOnlineLists] = useState<OnlineList[]>([])
  const [listsLoading, setListsLoading] = useState(false)
  const [accountRevision, setAccountRevision] = useState(0)
  const [accountEpoch, setAccountEpoch] = useState(0)
  const [selectedSnapshot, setSelectedSnapshot] =
    useState<ListSyncSnapshot | null>(null)
  const [snapshotLoading, setSnapshotLoading] = useState(false)
  const accountRef = useRef<string | null>(null)
  const accountGeneration = useRef(0)
  const discoveryRequest = useRef(0)
  const snapshotRequest = useRef(0)
  const selectedListRef = useRef<string | null>(null)
  const accessibleIds = useRef<Set<string> | null>(null)

  const closeOnlineList = useCallback(() => {
    selectedListRef.current = null
    snapshotRequest.current += 1
    setSelectedSnapshot(null)
    setSnapshotLoading(false)
    onCloseList()
  }, [onCloseList])

  const handleAccountChange = useCallback((nextAccount: string | null) => {
    if (accountRef.current !== nextAccount) {
      accountRef.current = nextAccount
      accountGeneration.current += 1
      setAccountEpoch(previous => previous + 1)
      discoveryRequest.current += 1
      accessibleIds.current = null
      closeOnlineList()
      setOnlineLists([])
      setListsLoading(false)
      onResetAccountUi()
      setMessage(null)
    }
  }, [closeOnlineList, onResetAccountUi, setMessage])

  const invalidateRequests = useCallback(() => {
    accountGeneration.current += 1
    discoveryRequest.current += 1
    snapshotRequest.current += 1
  }, [])

  const auth = useAuth(handleAccountChange, invalidateRequests)
  const { session } = auth
  const accountId = session?.user.id ?? null

  const loadOnlineLists = useCallback(async (userId: string) => {
    if (accountRef.current !== userId) return
    const generation = accountGeneration.current
    const request = ++discoveryRequest.current
    setListsLoading(true)
    const result = await Promise.resolve().then(() => supabase.rpc('get_my_online_lists'))
      .catch(() => null)
    if (!isCurrentRequest(userId, generation, request, accountRef.current,
        accountGeneration.current, discoveryRequest.current)) return
    setListsLoading(false)
    if (!result || result.error) {
      setMessage(feedback('Could not load online lists', 'error'))
      return
    }
    const { data } = result
    if (!Array.isArray(data)) {
      setMessage(feedback('Could not verify online lists', 'error'))
      return
    }
    const loadedLists = data as OnlineList[]
    const ids = new Set(loadedLists.map(list => list.id))
    accessibleIds.current = ids
    if (selectedListRef.current && !ids.has(selectedListRef.current)) {
      closeOnlineList()
    }
    setOnlineLists(loadedLists)
  }, [closeOnlineList, setMessage])

  const reconcileAccount = useCallback(async (userId: string) => {
    if (accountRef.current !== userId) return
    setAccountRevision(previous => previous + 1)
    await loadOnlineLists(userId)
  }, [loadOnlineLists])

  useEffect(() => {
    if (!accountId) return
    let cancelled = false
    const reconcile = () => {
      if (!cancelled) void reconcileAccount(accountId)
    }
    const onVisibility = () => {
      if (document.visibilityState === 'visible') reconcile()
    }
    const channel = supabase.channel(`jsimplelist:account:${accountId}`, {
      config: { private: true },
    }).on('broadcast', { event: 'access_changed' }, reconcile)
    // Auth is managed by the Supabase client; explicitly initialise it before joining.
    void supabase.realtime.setAuth().then(() => {
      if (!cancelled) channel.subscribe(status => {
        if (status === 'SUBSCRIBED') reconcile()
      })
    }).catch(() => {
      if (!cancelled) setMessage(feedback('Could not start account sync', 'error'))
    })
    reconcile()
    document.addEventListener('visibilitychange', onVisibility)
    window.addEventListener('online', reconcile)
    return () => {
      cancelled = true
      document.removeEventListener('visibilitychange', onVisibility)
      window.removeEventListener('online', reconcile)
      void supabase.removeChannel(channel)
    }
  }, [accountId, reconcileAccount, setMessage])

  const openOnlineList = useCallback(
    async (
      listId: string,
      refreshOnly = false,
      onVerified?: () => void,
    ) => {
      if (!accountId || accountRef.current !== accountId) return
      if (refreshOnly && selectedListRef.current !== listId) return
      if (accessibleIds.current && !accessibleIds.current.has(listId)) return
      if (!refreshOnly && selectedListRef.current !== listId) closeOnlineList()
      const generation = accountGeneration.current
      const request = ++snapshotRequest.current
      selectedListRef.current = listId
      setSnapshotLoading(true)
      const { data, error } = await supabase.rpc('get_list_sync_snapshot', {
        target_list_id: listId,
      })
      if (!isCurrentRequest(accountId, generation, request, accountRef.current,
          accountGeneration.current, snapshotRequest.current) || selectedListRef.current !== listId) return
      setSnapshotLoading(false)
      if (error) {
        setMessage(feedback('Could not load list contents', 'error'))
        // A transport failure is not proof that membership has been withdrawn.
        await loadOnlineLists(accountId)
        return
      }
      const snapshot = data as ListSyncSnapshot | null
      if (snapshot && isWithdrawnSnapshot(snapshot.state)) {
        // Invalidate discovery started before this authoritative withdrawal.
        discoveryRequest.current += 1
        accessibleIds.current?.delete(listId)
        closeOnlineList()
        setOnlineLists(previous => previous.filter(list => list.id !== listId))
        setMessage(feedback('List is no longer available', 'warning'))
        await loadOnlineLists(accountId)
        return
      }
      if (!snapshot || snapshot.state !== 'active' || snapshot.list?.id !== listId) {
        setMessage(feedback('Could not verify list contents', 'error'))
        return
      }
      if (accessibleIds.current && !accessibleIds.current.has(listId)) return
      setMessage(null)
      setSelectedSnapshot(snapshot)
      onVerified?.()
    },
    [accountId, closeOnlineList, loadOnlineLists, setMessage],
  )

  useEffect(() => {
    const listId = selectedSnapshot?.list?.id
    if (!accountId || !listId) return
    let cancelled = false
    const refresh = () => {
      if (!cancelled) void openOnlineList(listId, true)
    }
    const channel = supabase.channel(`jsimplelist:list:${listId}`, {
      config: { private: true },
    }).on('broadcast', { event: 'list_changed' }, ({ payload }) => {
      if (payload?.origin_client_id !== browserClientInstanceId) refresh()
    })
    void supabase.realtime.setAuth().then(() => {
      if (!cancelled) channel.subscribe(status => {
        if (status === 'SUBSCRIBED') refresh()
      })
    }).catch(() => {
      if (!cancelled) setMessage(feedback('Could not start realtime sync', 'error'))
    })
    return () => {
      cancelled = true
      void supabase.removeChannel(channel)
    }
  }, [accountId, selectedSnapshot?.list?.id, openOnlineList, setMessage])

  const getAccountGeneration = useCallback(() => accountGeneration.current, [])

  const isCurrentAccount = useCallback((account: string, generation: number) => {
    return accountRef.current === account && accountGeneration.current === generation
  }, [])

  return {
    auth, onlineLists, listsLoading, selectedSnapshot, snapshotLoading,
    closeOnlineList, loadOnlineLists, openOnlineList,
    getAccountGeneration, isCurrentAccount, accountRevision, accountEpoch, reconcileAccount,
  }
}
