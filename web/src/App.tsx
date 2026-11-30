import {
  useCallback,
  useEffect,
  useRef,
  useState,
} from 'react'
import type { Session } from '@supabase/supabase-js'
import {
  browserClientInstanceId,
  supabase,
} from './lib/supabase'
import { isCurrentRequest, isWithdrawnSnapshot } from './accessReconciliation'
import './App.css'

type AuthStep = 'email' | 'code'

type OnlineList = {
  id: string
  name: string
  kind: string
  role: string
  position: number
}

type OnlineItemSnapshot = {
  id: string
  list_id: string
  description: string
  quantity: number | null
  completed: boolean
  position: number
  created_at: string
  updated_at: string
  deleted_at: string | null
}

type OnlineListSnapshot = {
  id: string
  owner_id: string
  name: string
  kind: string
  created_at: string
  updated_at: string
  deleted_at: string | null
}

type ListSyncSnapshot = {
  state: string
  list_id?: string
  list?: OnlineListSnapshot
  items?: OnlineItemSnapshot[]
  deleted_at?: string
  removed_at?: string
}

function OnlineListName({ name }: { name: string }) {
  return (
    <span className="list-name-with-status">
      <span>{name}</span>
      <span
        className="online-list-status"
        role="img"
        aria-label="Online list"
        title="Online list"
      >
        <svg
          viewBox="0 0 24 24"
          aria-hidden="true"
          focusable="false"
        >
          <path
            d="M10.6 13.4a4 4 0 0 0 5.66 0l2.12-2.12a4 4 0 0 0-5.66-5.66L11.5 6.84"
            fill="none"
            stroke="currentColor"
            strokeWidth="2"
            strokeLinecap="round"
          />
          <path
            d="M13.4 10.6a4 4 0 0 0-5.66 0l-2.12 2.12a4 4 0 0 0 5.66 5.66l1.22-1.22"
            fill="none"
            stroke="currentColor"
            strokeWidth="2"
            strokeLinecap="round"
          />
        </svg>
      </span>
    </span>
  )
}

function App() {
  const [session, setSession] = useState<Session | null>(null)
  const [authReady, setAuthReady] = useState(false)
  const [authStep, setAuthStep] = useState<AuthStep>('email')
  const [email, setEmail] = useState('')
  const [code, setCode] = useState('')
  const [busy, setBusy] = useState(false)
  const [message, setMessage] = useState('')
  const [onlineLists, setOnlineLists] = useState<OnlineList[]>([])
  const [listsLoading, setListsLoading] = useState(false)
  const [selectedSnapshot, setSelectedSnapshot] =
    useState<ListSyncSnapshot | null>(null)
  const [snapshotLoading, setSnapshotLoading] = useState(false)
  const [newItemDescription, setNewItemDescription] = useState('')
  const [newItemQuantity, setNewItemQuantity] = useState('1')
  const [editingItemId, setEditingItemId] = useState<string | null>(null)
  const [editingFocus, setEditingFocus] =
    useState<'description' | 'quantity'>('description')
  const [editDescription, setEditDescription] = useState('')
  const [editQuantity, setEditQuantity] = useState('1')
  const [editingListName, setEditingListName] = useState(false)
  const [editListName, setEditListName] = useState('')
  const [listNameSaving, setListNameSaving] = useState(false)
  const [creatingList, setCreatingList] = useState(false)
  const [newListName, setNewListName] = useState('')
  const [newListKind, setNewListKind] = useState('TODO')
  const [listCreating, setListCreating] = useState(false)
  const cancelListRenameRef = useRef(false)
  const accountRef = useRef<string | null>(null)
  const accountGeneration = useRef(0)
  const discoveryRequest = useRef(0)
  const snapshotRequest = useRef(0)
  const selectedListRef = useRef<string | null>(null)
  const accessibleIds = useRef<Set<string> | null>(null)
  const accountId = session?.user.id ?? null

  const closeOnlineList = useCallback(() => {
    selectedListRef.current = null
    snapshotRequest.current += 1
    setSelectedSnapshot(null)
    setSnapshotLoading(false)
    setEditingItemId(null)
    setEditingListName(false)
    setEditDescription('')
    setEditQuantity('1')
    setEditListName('')
    setNewItemDescription('')
    setNewItemQuantity('1')
  }, [])

  useEffect(() => {
    let active = true
    let receivedAuthEvent = false
    function applySession(nextSession: Session | null) {
      if (!active) return
      const nextAccount = nextSession?.user.id ?? null
      if (accountRef.current !== nextAccount) {
        accountRef.current = nextAccount
        accountGeneration.current += 1
        discoveryRequest.current += 1
        accessibleIds.current = null
        closeOnlineList()
        setOnlineLists([])
        setListsLoading(false)
        setListCreating(false)
        setCreatingList(false)
        setMessage('')
      }
      setSession(nextSession)
      setAuthReady(true)
    }
    const { data: { subscription } } = supabase.auth.onAuthStateChange(
      (_event, nextSession) => {
        receivedAuthEvent = true
        applySession(nextSession)
      },
    )
    void supabase.auth.getSession().then(({ data }) => {
      if (!receivedAuthEvent) applySession(data.session)
    })
    return () => {
      active = false
      accountGeneration.current += 1
      discoveryRequest.current += 1
      snapshotRequest.current += 1
      subscription.unsubscribe()
    }
  }, [closeOnlineList])

  const loadOnlineLists = useCallback(async (userId: string) => {
    if (accountRef.current !== userId) return
    const generation = accountGeneration.current
    const request = ++discoveryRequest.current
    setListsLoading(true)
    const { data, error } = await supabase.rpc('get_my_online_lists')
    if (!isCurrentRequest(userId, generation, request, accountRef.current,
        accountGeneration.current, discoveryRequest.current)) return
    setListsLoading(false)
    if (error) {
      setMessage(error.message)
      return
    }
    if (!Array.isArray(data)) {
      setMessage('Could not verify online lists')
      return
    }
    const loadedLists = data as OnlineList[]
    const ids = new Set(loadedLists.map(list => list.id))
    accessibleIds.current = ids
    if (selectedListRef.current && !ids.has(selectedListRef.current)) {
      closeOnlineList()
    }
    setOnlineLists(loadedLists)
  }, [closeOnlineList])

  useEffect(() => {
    if (!accountId) return
    let cancelled = false
    const reconcile = () => {
      if (!cancelled) void loadOnlineLists(accountId)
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
    }).catch((error: unknown) => {
      if (!cancelled) setMessage(error instanceof Error ? error.message : 'Could not start account sync')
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
  }, [accountId, loadOnlineLists])

  async function createOnlineList() {
    if (!session || listCreating) {
      return
    }

    const trimmedName = newListName.trim()

    if (!trimmedName) {
      return
    }

    const creationAccount = session.user.id
    const creationGeneration = accountGeneration.current
    const listId = crypto.randomUUID()
    const now = new Date().toISOString()
    const nextPosition =
      onlineLists.length === 0
        ? 0
        : Math.max(...onlineLists.map((list) => list.position)) + 1

    setListCreating(true)
    setMessage('')

    const { error } = await supabase.rpc(
      'create_online_list',
      {
        target_list_id: listId,
        target_name: trimmedName,
        target_kind: newListKind,
        target_position: nextPosition,
        target_created_at: now,
        target_updated_at: now,
      },
    )

    if (accountRef.current !== creationAccount || accountGeneration.current !== creationGeneration) return
    setListCreating(false)

    if (error) {
      setMessage(error.message)
      return
    }

    setCreatingList(false)
    setNewListName('')
    setNewListKind('TODO')

    await loadOnlineLists(creationAccount)
    if (accountRef.current !== creationAccount || accountGeneration.current !== creationGeneration) return
    await openOnlineList(listId)
  }

  function startEditingListName() {
    const list = selectedSnapshot?.list

    if (!list) {
      return
    }

    cancelListRenameRef.current = false
    setEditListName(list.name)
    setEditingListName(true)
    setMessage('')
  }

  function cancelEditingListName() {
    cancelListRenameRef.current = true
    setEditingListName(false)
    setEditListName('')
  }

  async function saveEditedListName() {
    const list = selectedSnapshot?.list
    const trimmedName = editListName.trim()

    if (!list || !trimmedName || listNameSaving) {
      return
    }

    if (trimmedName === list.name) {
      setEditingListName(false)
      setEditListName('')
      return
    }

    setListNameSaving(true)
    setMessage('')

    const { error } = await supabase.rpc(
      'rename_online_list',
      {
        target_list_id: list.id,
        target_name: trimmedName,
        target_origin_client_id: browserClientInstanceId,
      },
    )

    setListNameSaving(false)

    if (error) {
      setMessage(error.message)
      return
    }

    setEditingListName(false)
    setEditListName('')

    await openOnlineList(list.id, true)

    if (session) {
      await loadOnlineLists(session.user.id)
    }
  }

  async function updateOnlineItem(
    item: OnlineItemSnapshot,
    completed: boolean,
  ) {
    setMessage('')

    const updatedItem = {
      id: item.id,
      list_id: item.list_id,
      description: item.description,
      quantity: item.quantity,
      completed,
      position: item.position,
      created_at: item.created_at,
      updated_at: new Date().toISOString(),
      deleted_at: item.deleted_at,
      origin_client_id: browserClientInstanceId,
    }

    const { error } = await supabase
      .from('items')
      .upsert(updatedItem)

    if (error) {
      setMessage(error.message)
      return
    }

    await openOnlineList(item.list_id, true)
  }

  async function uncheckAllItems() {
    const list = selectedSnapshot?.list
    const completedItems =
      (selectedSnapshot?.items ?? [])
        .filter(
          (item) =>
            item.deleted_at === null &&
            item.completed,
        )

    if (!list || completedItems.length === 0) {
      return
    }

    const updatedAt = new Date().toISOString()

    const updatedItems =
      completedItems.map((item) => ({
        id: item.id,
        list_id: item.list_id,
        description: item.description,
        quantity: item.quantity,
        completed: false,
        position: item.position,
        created_at: item.created_at,
        updated_at: updatedAt,
        deleted_at: item.deleted_at,
        origin_client_id: browserClientInstanceId,
      }))

    setMessage('')

    const { error } = await supabase
      .from('items')
      .upsert(updatedItems)

    if (error) {
      setMessage(error.message)
      return
    }

    await openOnlineList(list.id, true)
  }

  function startEditingItem(
    item: OnlineItemSnapshot,
    focus: 'description' | 'quantity',
  ) {
    setEditingItemId(item.id)
    setEditingFocus(focus)
    setEditDescription(item.description)
    setEditQuantity(
      item.quantity === null
        ? '1'
        : String(item.quantity),
    )
    setMessage('')
  }

  function cancelEditingItem() {
    setEditingItemId(null)
    setEditDescription('')
    setEditQuantity('1')
  }

  async function saveEditedItem(item: OnlineItemSnapshot) {
    const trimmedDescription = editDescription.trim()

    if (!trimmedDescription) {
      return
    }

    let quantity = item.quantity

    if (selectedSnapshot?.list?.kind === 'SHOPPING') {
      const trimmedQuantity = editQuantity.trim()
      const integerText = /^[+-]?\d+$/.test(trimmedQuantity)
      const parsedQuantity =
        integerText ? Number(trimmedQuantity) : Number.NaN

      quantity =
        Number.isInteger(parsedQuantity) &&
        parsedQuantity >= -2147483648 &&
        parsedQuantity <= 2147483647
          ? Math.max(parsedQuantity, 1)
          : 1
    }

    const updatedItem = {
      id: item.id,
      list_id: item.list_id,
      description: trimmedDescription,
      quantity,
      completed: item.completed,
      position: item.position,
      created_at: item.created_at,
      updated_at: new Date().toISOString(),
      deleted_at: item.deleted_at,
      origin_client_id: browserClientInstanceId,
    }

    setMessage('')

    const { error } = await supabase
      .from('items')
      .upsert(updatedItem)

    if (error) {
      setMessage(error.message)
      return
    }

    cancelEditingItem()
    await openOnlineList(item.list_id, true)
  }

  async function deleteOnlineItem(item: OnlineItemSnapshot) {
    setMessage('')

    const { error } = await supabase.rpc(
      'delete_online_item',
      {
        target_item_id: item.id,
        target_origin_client_id: browserClientInstanceId,
      },
    )

    if (error) {
      setMessage(error.message)
      return
    }

    if (editingItemId === item.id) {
      cancelEditingItem()
    }

    await openOnlineList(item.list_id, true)
  }

  async function deleteAllOnlineItems() {
    const list = selectedSnapshot?.list
    const activeItems =
      (selectedSnapshot?.items ?? [])
        .filter((item) => item.deleted_at === null)

    if (!list || activeItems.length === 0) {
      return
    }

    const confirmed = window.confirm(
      `Delete all ${activeItems.length} ${
        activeItems.length === 1 ? 'item' : 'items'
      } from "${list.name}"?`,
    )

    if (!confirmed) {
      return
    }

    setMessage('')

    const { error } = await supabase.rpc(
      'delete_all_online_items',
      {
        target_list_id: list.id,
        target_origin_client_id: browserClientInstanceId,
      },
    )

    if (error) {
      setMessage(error.message)
      return
    }

    cancelEditingItem()
    await openOnlineList(list.id, true)
  }

  async function addOnlineItem() {
    const list = selectedSnapshot?.list
    const trimmedDescription = newItemDescription.trim()

    if (!list || !trimmedDescription) {
      return
    }

    let quantity: number | null = null

    if (list.kind === 'SHOPPING') {
      const trimmedQuantity = newItemQuantity.trim()
      const integerText = /^[+-]?\d+$/.test(trimmedQuantity)
      const parsedQuantity =
        integerText ? Number(trimmedQuantity) : Number.NaN

      quantity =
        Number.isInteger(parsedQuantity) &&
        parsedQuantity >= -2147483648 &&
        parsedQuantity <= 2147483647
          ? Math.max(parsedQuantity, 1)
          : 1
    }

    const activeItems =
      (selectedSnapshot.items ?? [])
        .filter((item) => item.deleted_at === null)

    const minimumPosition =
      activeItems.length === 0
        ? 10
        : Math.min(...activeItems.map((item) => item.position))

    const now = new Date().toISOString()

    const newItem = {
      id: crypto.randomUUID(),
      list_id: list.id,
      description: trimmedDescription,
      quantity,
      completed: false,
      position: minimumPosition - 10,
      created_at: now,
      updated_at: now,
      deleted_at: null,
      origin_client_id: browserClientInstanceId,
    }

    setMessage('')

    const { error } = await supabase
      .from('items')
      .insert(newItem)

    if (error) {
      setMessage(error.message)
      return
    }

    setNewItemDescription('')

    if (list.kind === 'SHOPPING') {
      setNewItemQuantity('1')
    }

    await openOnlineList(list.id, true)
  }

  const openOnlineList = useCallback(
    async (listId: string, refreshOnly = false) => {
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
        setMessage(error.message)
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
        setMessage('List is no longer available')
        await loadOnlineLists(accountId)
        return
      }
      if (!snapshot || snapshot.state !== 'active' || snapshot.list?.id !== listId) {
        setMessage('Could not verify list contents')
        return
      }
      if (accessibleIds.current && !accessibleIds.current.has(listId)) return
      setMessage('')
      setSelectedSnapshot(snapshot)
    },
    [accountId, closeOnlineList, loadOnlineLists],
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
    }).catch((error: unknown) => {
      if (!cancelled) setMessage(error instanceof Error ? error.message : 'Could not start realtime sync')
    })
    return () => {
      cancelled = true
      void supabase.removeChannel(channel)
    }
  }, [accountId, selectedSnapshot?.list?.id, openOnlineList])

  async function requestOtp() {
    const trimmedEmail = email.trim()

    if (!trimmedEmail) {
      return
    }

    setBusy(true)
    setMessage('')

    const { error } = await supabase.auth.signInWithOtp({
      email: trimmedEmail,
    })

    setBusy(false)

    if (error) {
      setMessage(error.message)
      return
    }

    setEmail(trimmedEmail)
    setCode('')
    setAuthStep('code')
  }

  async function verifyOtp() {
    const trimmedCode = code.trim()

    if (!trimmedCode) {
      return
    }

    setBusy(true)
    setMessage('')

    const { error } = await supabase.auth.verifyOtp({
      email,
      token: trimmedCode,
      type: 'email',
    })

    setBusy(false)

    if (error) {
      setMessage(error.message)
      return
    }

    setCode('')
  }

  async function signOut() {
    setBusy(true)
    setMessage('')

    const { error } = await supabase.auth.signOut()

    setBusy(false)

    if (error) {
      setMessage(error.message)
      return
    }

    setAuthStep('email')
    setCode('')
  }

  if (!authReady) {
    return (
      <main className="app-shell">
        <section className="auth-panel">
          <h1>JSimpleList</h1>
          <p>Loading</p>
        </section>
      </main>
    )
  }

  if (session && selectedSnapshot?.list) {
    const activeItems =
      (selectedSnapshot.items ?? [])
        .filter((item) => item.deleted_at === null)
        .sort((left, right) => {
          if (left.completed !== right.completed) {
            return left.completed ? 1 : -1
          }

          if (left.position !== right.position) {
            return left.position - right.position
          }

          return left.created_at.localeCompare(right.created_at)
        })

    const hasCompletedItems =
      activeItems.some((item) => item.completed)

    const itemCount = activeItems.length

    const currentListRole =
      onlineLists.find(
        (list) => list.id === selectedSnapshot.list?.id,
      )?.role

    const canRenameList =
      currentListRole === 'owner'

    return (
      <main className="app-shell">
        <section className="auth-panel list-panel">
          <div className="list-header">
            <div>
              <p className="app-brand">JSimpleList</p>
              <h1>
                {editingListName ? (
                  <span className="list-name-with-status">
                    <input
                      type="text"
                      className="list-name-edit"
                      aria-label="List name"
                      autoFocus
                      maxLength={100}
                      value={editListName}
                      disabled={listNameSaving}
                      onFocus={(event) => {
                        event.currentTarget.select()
                      }}
                      onChange={(event) => {
                        setEditListName(event.target.value)
                      }}
                      onBlur={() => {
                        if (cancelListRenameRef.current) {
                          cancelListRenameRef.current = false
                          return
                        }

                        void saveEditedListName()
                      }}
                      onKeyDown={(event) => {
                        if (event.key === 'Enter') {
                          event.preventDefault()
                          void saveEditedListName()
                        } else if (event.key === 'Escape') {
                          event.preventDefault()
                          cancelEditingListName()
                        }
                      }}
                    />

                    <span
                      className="online-list-status"
                      role="img"
                      aria-label="Online list"
                      title="Online list"
                    >
                      <svg
                        viewBox="0 0 24 24"
                        aria-hidden="true"
                        focusable="false"
                      >
                        <path
                          d="M10.6 13.4a4 4 0 0 0 5.66 0l2.12-2.12a4 4 0 0 0-5.66-5.66L11.5 6.84"
                          fill="none"
                          stroke="currentColor"
                          strokeWidth="2"
                          strokeLinecap="round"
                        />
                        <path
                          d="M13.4 10.6a4 4 0 0 0-5.66 0l-2.12 2.12a4 4 0 0 0 5.66 5.66l1.22-1.22"
                          fill="none"
                          stroke="currentColor"
                          strokeWidth="2"
                          strokeLinecap="round"
                        />
                      </svg>
                    </span>
                  </span>
                ) : canRenameList ? (
                  <button
                    type="button"
                    className="list-name-button"
                    aria-label={`Rename ${selectedSnapshot.list.name}`}
                    onClick={startEditingListName}
                  >
                    <OnlineListName
                      name={selectedSnapshot.list.name}
                    />
                  </button>
                ) : (
                  <OnlineListName
                    name={selectedSnapshot.list.name}
                  />
                )}
              </h1>
              <p className="secondary">
                {selectedSnapshot.list.kind === 'TODO'
                  ? 'To-do'
                  : selectedSnapshot.list.kind === 'SHOPPING'
                    ? 'Shopping'
                    : 'Discussion points'}
                {' · '}
                {itemCount} {itemCount === 1 ? 'item' : 'items'}
              </p>
            </div>

            <button
              type="button"
              className="secondary-button compact-button"
              onClick={closeOnlineList}
            >
              Lists
            </button>
          </div>

          <form
            className="item-entry-form"
            onSubmit={(event) => {
              event.preventDefault()
              void addOnlineItem()
            }}
          >
            {selectedSnapshot.list.kind === 'SHOPPING' && (
              <input
                type="text"
                inputMode="numeric"
                className="item-entry-quantity"
                aria-label="Quantity"
                value={newItemQuantity}
                onFocus={(event) => {
                  event.currentTarget.select()
                }}
                onChange={(event) => {
                  setNewItemQuantity(event.target.value)
                }}
              />
            )}

            <input
              type="text"
              className="item-entry-description"
              aria-label="Item"
              placeholder="Item"
              autoComplete="off"
              value={newItemDescription}
              onChange={(event) => {
                setNewItemDescription(event.target.value)
              }}
            />

            <button
              type="submit"
              className="item-entry-add"
              disabled={
                snapshotLoading ||
                newItemDescription.trim().length === 0
              }
            >
              Add
            </button>
          </form>

          {activeItems.length > 0 && (
            <div className="item-heading-row">
              <button
                type="button"
                className={`item-check item-check-button ${
                  hasCompletedItems ? 'checked' : ''
                }`}
                aria-label="Uncheck all completed items"
                disabled={!hasCompletedItems || snapshotLoading}
                onClick={() => {
                  void uncheckAllItems()
                }}
              >
                {hasCompletedItems ? '✓' : ''}
              </button>

              {selectedSnapshot.list.kind === 'SHOPPING' && (
                <span className="item-heading-quantity">
                  Qty
                </span>
              )}

              <span className="item-heading-description">
                Item
              </span>

              <button
                type="button"
                className="secondary-button compact-button item-delete-all-button"
                disabled={snapshotLoading}
                onClick={() => {
                  void deleteAllOnlineItems()
                }}
              >
                Delete all
              </button>
            </div>
          )}

          {activeItems.length === 0 ? (
            <p className="secondary">
              No items
            </p>
          ) : (
            <div className="item-rows">
              {activeItems.map((item) => (
                <div
                  key={item.id}
                  className={`item-row ${
                    item.completed ? 'completed' : ''
                  }`}
                  onBlur={(event) => {
                    if (
                      editingItemId === item.id &&
                      !event.currentTarget.contains(event.relatedTarget)
                    ) {
                      cancelEditingItem()
                    }
                  }}
                >
                  <button
                    type="button"
                    className={`item-check item-check-button ${
                      item.completed ? 'checked' : ''
                    }`}
                    aria-label={
                      item.completed
                        ? `Uncheck ${item.description}`
                        : `Check ${item.description}`
                    }
                    onClick={() => {
                      void updateOnlineItem(
                        item,
                        !item.completed,
                      )
                    }}
                  >
                    {item.completed ? '✓' : ''}
                  </button>

                  {editingItemId === item.id ? (
                    <>
                      {selectedSnapshot.list?.kind === 'SHOPPING' && (
                        <input
                          type="text"
                          inputMode="numeric"
                          className="item-edit-quantity"
                          aria-label="Quantity"
                          value={editQuantity}
                          autoFocus={editingFocus === 'quantity'}
                          onFocus={(event) => {
                            event.currentTarget.select()
                          }}
                          onChange={(event) => {
                            setEditQuantity(event.target.value)
                          }}
                          onKeyDown={(event) => {
                            if (event.key === 'Escape') {
                              cancelEditingItem()
                            }
                          }}
                        />
                      )}

                      <input
                        type="text"
                        className="item-edit-description"
                        aria-label="Item"
                        autoComplete="off"
                        value={editDescription}
                        autoFocus={editingFocus === 'description'}
                        onFocus={(event) => {
                          const length = event.currentTarget.value.length
                          event.currentTarget.setSelectionRange(
                            length,
                            length,
                          )
                        }}
                        onChange={(event) => {
                          setEditDescription(event.target.value)
                        }}
                        onKeyDown={(event) => {
                          if (event.key === 'Enter') {
                            event.preventDefault()
                            void saveEditedItem(item)
                          } else if (event.key === 'Escape') {
                            cancelEditingItem()
                          }
                        }}
                      />

                      <button
                        type="button"
                        className="secondary-button compact-button item-edit-action"
                        disabled={editDescription.trim().length === 0}
                        onClick={() => {
                          void saveEditedItem(item)
                        }}
                      >
                        Save
                      </button>

                      <button
                        type="button"
                        className="secondary-button compact-button item-edit-action"
                        onClick={cancelEditingItem}
                      >
                        Cancel
                      </button>
                    </>
                  ) : (
                    <>
                      {selectedSnapshot.list?.kind === 'SHOPPING' && (
                        <button
                          type="button"
                          className="item-quantity item-quantity-button"
                          onClick={() => {
                            startEditingItem(item, 'quantity')
                          }}
                        >
                          {item.quantity ?? ''}
                        </button>
                      )}

                      <button
                        type="button"
                        className="item-description item-description-button"
                        onClick={() => {
                          startEditingItem(item, 'description')
                        }}
                      >
                        {item.description}
                      </button>

                      <button
                        type="button"
                        className="secondary-button compact-button item-delete-button"
                        onClick={() => {
                          void deleteOnlineItem(item)
                        }}
                      >
                        Delete
                      </button>
                    </>
                  )}
                </div>
              ))}
            </div>
          )}

          <button
            type="button"
            className="secondary-button compact-button"
            disabled={snapshotLoading}
            onClick={() => {
              void openOnlineList(selectedSnapshot.list!.id)
            }}
          >
            {snapshotLoading ? 'Refreshing' : 'Refresh'}
          </button>

          {message && (
            <p className="message">{message}</p>
          )}
        </section>
      </main>
    )
  }

  if (session) {
    return (
      <main className="app-shell">
        <section className="auth-panel list-panel">
          <h1>JSimpleList</h1>
          <p className="secondary signed-in">
            Signed in as {session.user.email}
          </p>

          <div className="online-lists">
            <div className="online-lists-heading">
              <h2>Lists</h2>

              <div className="online-lists-actions">
                <button
                  type="button"
                  className="secondary-button compact-button"
                  disabled={listsLoading || listCreating}
                  onClick={() => {
                    setCreatingList((current) => !current)
                    setMessage('')
                  }}
                >
                  {creatingList ? 'Cancel' : 'New list'}
                </button>

                <button
                  type="button"
                  className="secondary-button compact-button"
                  disabled={listsLoading || listCreating}
                  onClick={() => {
                    void loadOnlineLists(session.user.id)
                  }}
                >
                  {listsLoading ? 'Refreshing' : 'Refresh'}
                </button>
              </div>
            </div>

            {creatingList && (
              <form
                className="new-list-form"
                onSubmit={(event) => {
                  event.preventDefault()
                  void createOnlineList()
                }}
              >
                <input
                  type="text"
                  aria-label="List name"
                  placeholder="List name"
                  maxLength={100}
                  autoFocus
                  value={newListName}
                  disabled={listCreating}
                  onChange={(event) => {
                    setNewListName(event.target.value)
                  }}
                />

                <select
                  aria-label="List type"
                  value={newListKind}
                  disabled={listCreating}
                  onChange={(event) => {
                    setNewListKind(event.target.value)
                  }}
                >
                  <option value="TODO">To-do</option>
                  <option value="SHOPPING">Shopping</option>
                  <option value="DISCUSSION">Discussion points</option>
                </select>

                <button
                  type="submit"
                  disabled={
                    listCreating ||
                    newListName.trim().length === 0
                  }
                >
                  {listCreating ? 'Creating' : 'Create'}
                </button>
              </form>
            )}

            {listsLoading && onlineLists.length === 0 ? (
              <p className="secondary">
                Loading lists
              </p>
            ) : onlineLists.length === 0 ? (
              <p className="secondary">
                No lists available
              </p>
            ) : (
              <div className="online-list-rows">
                {onlineLists.map((list) => (
                  <button
                    key={list.id}
                    type="button"
                    className="online-list-row"
                    disabled={snapshotLoading}
                    onClick={() => void openOnlineList(list.id)}
                  >
                    <div>
                      <strong>
                        <OnlineListName name={list.name} />
                      </strong>
                      <span>
                        {list.kind === 'TODO'
                          ? 'To-do'
                          : list.kind === 'SHOPPING'
                            ? 'Shopping'
                            : 'Discussion points'}
                      </span>
                    </div>

                    <span className="list-role">
                      {list.role === 'owner'
                        ? 'Owner'
                        : 'Shared'}
                    </span>
                  </button>
                ))}
              </div>
            )}
          </div>

          <button
            type="button"
            className="secondary-button compact-button"
            disabled={busy}
            onClick={() => void signOut()}
          >
            Sign out
          </button>

          {message && (
            <p className="message">{message}</p>
          )}
        </section>
      </main>
    )
  }

  return (
    <main className="app-shell">
      <section className="auth-panel">
        <h1>JSimpleList</h1>

        {authStep === 'email' ? (
          <>
            <p className="secondary">
              Sign in to access your online lists
            </p>

            <label htmlFor="email">
              Email address
            </label>

            <input
              id="email"
              type="email"
              autoComplete="email"
              value={email}
              disabled={busy}
              onChange={(event) => setEmail(event.target.value)}
              onKeyDown={(event) => {
                if (event.key === 'Enter') {
                  void requestOtp()
                }
              }}
            />

            <button
              type="button"
              disabled={busy || !email.trim()}
              onClick={() => void requestOtp()}
            >
              {busy ? 'Sending' : 'Send code'}
            </button>
          </>
        ) : (
          <>
            <p className="secondary">
              Enter the six-digit code sent to {email}
            </p>

            <label htmlFor="code">
              Verification code
            </label>

            <input
              id="code"
              type="text"
              inputMode="numeric"
              autoComplete="one-time-code"
              maxLength={6}
              value={code}
              disabled={busy}
              onChange={(event) => {
                setCode(
                  event.target.value
                    .replace(/\D/g, '')
                    .slice(0, 6),
                )
              }}
              onKeyDown={(event) => {
                if (event.key === 'Enter' && code.length === 6) {
                  void verifyOtp()
                }
              }}
            />

            <button
              type="button"
              disabled={busy || code.length !== 6}
              onClick={() => void verifyOtp()}
            >
              {busy ? 'Signing in' : 'Sign in'}
            </button>

            <button
              type="button"
              className="secondary-button"
              disabled={busy}
              onClick={() => {
                setAuthStep('email')
                setCode('')
                setMessage('')
              }}
            >
              Use another email address
            </button>
          </>
        )}

        {message && (
          <p className="message">{message}</p>
        )}
      </section>
    </main>
  )
}

export default App