import { feedback, type FeedbackMessage } from './feedback'
import { useCallback, useEffect, useRef, useState } from 'react'
import { AuthPanel } from './auth/AuthPanel'
import * as mutations from './lists/mutations'
import { createMutationGate, normaliseQuantity } from './lists/mutationSupport'
import { moveEntry, sameOrder } from './lists/ordering'
import { useOnlineLists } from './lists/useOnlineLists'
import type { OnlineItemSnapshot } from './lists/types'
import { OpenList } from './lists/OpenList'
import { MyLists } from './lists/MyLists'
import { PendingInvitations } from './sharing/PendingInvitations'
import { useInvitations } from './sharing/useInvitations'
import { readInvitationLink } from './sharing/invitationLink'
import { readListNotificationLink } from './sharing/listNotificationLink'
import {
  notifyListMembers,
  processNotificationDelivery,
} from './sharing/listNotificationApi'
import { OwnerSharing } from './sharing/OwnerSharing'
import { BlockedSenders } from './sharing/BlockedSenders'
import { AccountSettings } from './auth/AccountSettings'
import { Support } from './support/Support'
import { useSupportUnread } from './support/useSupportUnread'
import { ProfileSetup } from './auth/ProfileSetup'
import { useProfileSetup } from './auth/useProfileSetup'
import { ActionMenu } from './components/ActionMenu'
import './App.css'

const DEFAULT_LIST_KIND = 'SHOPPING'

function App() {
  const [message, setMessage] = useState<FeedbackMessage | null>(null)
  const [sharingOpen, setSharingOpen] = useState(false)
  const [invitationView, setInvitationView] =
    useState<boolean | null>(null)
  const [blockedSendersOpen, setBlockedSendersOpen] = useState(false)
  const [accountSettingsOpen, setAccountSettingsOpen] = useState(false)
  const [supportOpen, setSupportOpen] = useState(false)
  const [invitationLink, setInvitationLink] = useState(() =>
    readInvitationLink(window.location.pathname, window.location.search))

  const [listNotificationLink, setListNotificationLink] = useState(() =>
    readListNotificationLink(
      window.location.pathname,
      window.location.search,
    ))

  const [listLinkRetry, setListLinkRetry] = useState(0)

  const dismissListNotificationLink = useCallback(() => {
    setListNotificationLink(null)

    if (
      readListNotificationLink(
        window.location.pathname,
        window.location.search,
      )
    ) {
      window.history.replaceState(
        window.history.state,
        '',
        '/',
      )
    }
  }, [])

  function dismissInvitationLink() {
    setInvitationLink(null)
    window.history.replaceState(window.history.state, '', '/')
  }
  const [newItemDescription, setNewItemDescription] = useState('')
  const [newItemQuantity, setNewItemQuantity] = useState('1')
  const [editingItemId, setEditingItemId] = useState<string | null>(null)
  const [editingFocus, setEditingFocus] =
    useState<'description' | 'quantity'>('description')
  const [editDescription, setEditDescription] = useState('')
  const [editQuantity, setEditQuantity] = useState('1')
  const [editingListName, setEditingListName] = useState(false)
  const [editListName, setEditListName] = useState('')
  const [mutationBusy, setMutationBusy] = useState(false)
  const mutationGate = useRef(createMutationGate())
  const notificationRequestIds = useRef(new Map<string, string>())
  const [creatingList, setCreatingList] = useState(false)
  const [newListName, setNewListName] = useState('')
  const [newListKind, setNewListKind] = useState(DEFAULT_LIST_KIND)
  const [listCreating, setListCreating] = useState(false)
  const [completionUndo, setCompletionUndo] = useState<{
    listId: string
    completed: boolean
    items: mutations.BulkCompletionItem[]
  } | null>(null)

  const cancelListRenameRef = useRef(false)
  const resetListEditing = useCallback(() => {
    setCompletionUndo(null)
    setSharingOpen(false)
    mutationGate.current.invalidate()
    setMutationBusy(false)
    setListCreating(false)
    cancelListRenameRef.current = false
    setEditingItemId(null)
    setEditingListName(false)
    setEditDescription('')
    setEditQuantity('1')
    setEditListName('')
    setNewItemDescription('')
    setNewItemQuantity('1')
  }, [])

  const resetAccountUi = useCallback(() => {
    notificationRequestIds.current.clear()
    setInvitationView(null)
    setSupportOpen(false)
    setAccountSettingsOpen(false)
    setBlockedSendersOpen(false)
    setListCreating(false)
    setCreatingList(false)
    setNewListName('')
    setNewListKind(DEFAULT_LIST_KIND)
  }, [])

  const {
    auth, onlineLists, listsLoading, selectedSnapshot, snapshotLoading,
    closeOnlineList, loadOnlineLists, openOnlineList,
    getAccountGeneration, isCurrentAccount, accountRevision, accountEpoch, reconcileAccount,
  } = useOnlineLists(resetListEditing, resetAccountUi, setMessage)
  const { session, authReady, busy, signOut, deleteAccount, message: authMessage } = auth

  const profileSetup = useProfileSetup(
    session?.user.id ?? null,
    accountEpoch,
    getAccountGeneration,
    isCurrentAccount,
  )
  const invitationState = useInvitations({
    accountId: session?.user.id ?? null,
    accountEpoch, accountRevision, getAccountGeneration, isCurrentAccount, loadOnlineLists,
  })

  const supportUnread = useSupportUnread(
    session?.user.id ?? null,
    accountEpoch,
    getAccountGeneration,
    isCurrentAccount,
  )

  const linkAccountId = session?.user.id ?? null

  useEffect(() => {
    const listId = listNotificationLink?.id

    if (
      !authReady ||
      !linkAccountId ||
      !listId ||
      busy ||
      profileSetup.status !== 'ready'
    ) return

    const generation = getAccountGeneration()
    let cancelled = false

    const current = () =>
      !cancelled &&
      isCurrentAccount(linkAccountId, generation)

    void (async () => {
      await loadOnlineLists(linkAccountId)

      if (!current()) return

      await openOnlineList(listId, false, () => {
        if (current()) {
          dismissListNotificationLink()
        }
      })
    })().catch(() => {
      if (current()) {
        setMessage(feedback(
          'Could not open the shared list',
          'warning',
        ))
      }
    })

    return () => {
      cancelled = true
    }
  }, [
    authReady,
    busy,
    linkAccountId,
    accountEpoch,
    listNotificationLink,
    listLinkRetry,
    profileSetup.status,
    getAccountGeneration,
    isCurrentAccount,
    loadOnlineLists,
    openOnlineList,
    dismissListNotificationLink,
  ])

  // One write at a time in the current view; navigation invalidates its UI result.
  async function runMutation(
    failureMessage: string,
    write: () => PromiseLike<{ error: unknown }>,
    afterSave: (isCurrent: () => boolean) => Promise<void>,
  ) {
    if (!session || busy) return
    const account = session.user.id
    const generation = getAccountGeneration()
    if (!isCurrentAccount(account, generation)) return
    const gate = mutationGate.current
    const ticket = gate.acquire()
    if (!ticket) return
    const isCurrent = () => gate.isCurrent(ticket) && isCurrentAccount(account, generation)
    setMutationBusy(true)
    setCompletionUndo(null)
    setMessage(null)
    let saved = false
    try {
      const { error } = await write()
      if (!isCurrent()) return
      if (error) {
        setMessage(feedback(failureMessage, 'error'))
        return
      }
      saved = true
      await afterSave(isCurrent)
    } catch {
      if (isCurrent()) setMessage(saved
        ? feedback('Saved, but could not refresh', 'warning')
        : feedback(failureMessage, 'error'))
    } finally {
      if (gate.release(ticket) && isCurrentAccount(account, generation)) {
        setMutationBusy(false)
        setListCreating(false)
      }
    }
  }

  async function notifyCurrentListMembers() {
    const list = selectedSnapshot?.list

    if (
      !session ||
      !list ||
      busy ||
      snapshotLoading ||
      editingListName ||
      editingItemId !== null ||
      mutationGate.current.isBusy()
    ) return

    const accountId = session.user.id
    const generation = getAccountGeneration()

    if (!isCurrentAccount(accountId, generation)) return

    const gate = mutationGate.current

    if (gate.hasOutstanding()) {
      setMessage(feedback(
        'Wait for outstanding changes to finish before notifying members',
        'warning',
      ))
      return
    }

    const ticket = gate.acquire()

    if (!ticket) return

    const isCurrent = () =>
      gate.isCurrent(ticket) &&
      isCurrentAccount(accountId, generation)

    const key = `${accountId}:${list.id}`

    let requestId = notificationRequestIds.current.get(key)

    if (!requestId) {
      requestId = crypto.randomUUID()
      notificationRequestIds.current.set(key, requestId)
    }

    setMutationBusy(true)
    setMessage(null)

    try {
      const result = await notifyListMembers(
        accountId,
        list.id,
        requestId,
      )

      if (isCurrentAccount(accountId, generation)) {
        notificationRequestIds.current.delete(key)
      }

      if (isCurrent()) {
        if (result.status === 'no_recipients') {
          setMessage(feedback(
            'There are no other members to notify',
            'warning',
          ))
        } else {
          const count = result.recipient_count

          setMessage(feedback(
            `Notification queued for ${count} ${count === 1 ? 'member' : 'members'}`,
            'success',
          ))
        }
      }

      if (
        result.recipient_count > 0 &&
        isCurrentAccount(accountId, generation)
      ) {
        // Delivery scheduling remains authoritative.
        // Failure to invoke the worker does not undo submission.
        void processNotificationDelivery().catch(() => {
          console.warn('Immediate notification delivery unavailable')
        })
      }
    } catch (error) {
      if (isCurrent()) {
        setMessage(feedback(
          error instanceof Error
            ? error.message
            : 'Could not confirm notification request. Retry to check',
          'warning',
        ))
      }
    } finally {
      if (
        gate.release(ticket) &&
        isCurrentAccount(accountId, generation)
      ) {
        setMutationBusy(false)
      }
    }
  }

  async function createOnlineList() {
    const name = newListName.trim()
    if (!session || !name || mutationGate.current.isBusy()) return
    const account = session.user.id
    const id = crypto.randomUUID()
    const position = onlineLists.length ? Math.max(...onlineLists.map(list => list.position)) + 1 : 0
    await runMutation('Could not create list', () => {
      setListCreating(true)
      return mutations.createList(id, name, newListKind, position)
    }, async isCurrent => {
      setCreatingList(false)
      setNewListName('')
      setNewListKind(DEFAULT_LIST_KIND)
      await loadOnlineLists(account)
      if (isCurrent()) await openOnlineList(id)
    })
  }

  function startEditingListName() {
    const list = selectedSnapshot?.list
    if (!list || mutationGate.current.isBusy()) return
    cancelListRenameRef.current = false
    setEditListName(list.name)
    setEditingListName(true)
    setMessage(null)
  }

  function cancelEditingListName() {
    if (mutationGate.current.isBusy()) return
    cancelListRenameRef.current = true
    setEditingListName(false)
    setEditListName('')
  }

  async function saveEditedListName() {
    const list = selectedSnapshot?.list
    const name = editListName.trim()
    if (!list || !session || !name || mutationGate.current.isBusy()) return
    if (name === list.name) {
      setEditingListName(false)
      setEditListName('')
      return
    }
    const account = session.user.id
    await runMutation('Could not rename list', () => mutations.renameList(list.id, name), async isCurrent => {
      setEditingListName(false)
      setEditListName('')
      await openOnlineList(list.id, true)
      if (isCurrent()) await loadOnlineLists(account)
    })
  }

  async function updateOnlineItem(item: OnlineItemSnapshot, completed: boolean) {
    await runMutation('Could not update item', () => mutations.updateItems([item], { completed }), async () => {
      await openOnlineList(item.list_id, true)
    })
  }

  async function reorderPersonalLists(
    movedId: string,
    targetId: string,
  ) {
    if (!session || listsLoading || listCreating ||
        mutationGate.current.isBusy()) return

    const accountId = session.user.id
    const generation = getAccountGeneration()
    const desired = moveEntry(onlineLists, movedId, targetId)

    if (sameOrder(onlineLists, desired)) return

    let conflicted = false

    await runMutation('Could not reorder lists', async () => {
      if (!isCurrentAccount(accountId, generation)) {
        return { error: new Error('Account changed') }
      }

      const result = await mutations.reorderLists(
        onlineLists.map(list => list.id),
        desired.map(list => list.id),
      )

      if (result.error) return result

      if (result.data?.status === 'conflict') {
        conflicted = true
        return { error: null }
      }

      if (result.data?.status !== 'applied') {
        return { error: new Error('Unconfirmed list reorder') }
      }

      return { error: null }
    }, async isCurrent => {
      await loadOnlineLists(accountId)

      if (isCurrent() && conflicted) {
        setMessage(feedback('List order changed elsewhere. Please try again', 'warning'))
      }
    })
  }

  async function reorderOnlineItems(
    movedId: string,
    targetId: string,
  ) {
    const list = selectedSnapshot?.list
    if (!session || !list || mutationGate.current.isBusy()) return

    const accountId = session.user.id
    const generation = getAccountGeneration()

    const current = (selectedSnapshot.items ?? [])
      .filter(item => item.deleted_at === null)
      .sort((left, right) =>
        Number(left.completed) - Number(right.completed) ||
        left.position - right.position ||
        left.created_at.localeCompare(right.created_at) ||
        left.id.localeCompare(right.id),
      )

    const desired = moveEntry(current, movedId, targetId)

    if (sameOrder(current, desired)) return

    let conflicted = false

    await runMutation('Could not reorder items', async () => {
      const state = await mutations.getListOrderState(list.id)

      if (state.error) return state

      if (!isCurrentAccount(accountId, generation)) {
        return { error: new Error('Account changed') }
      }

      const canonical = state.data

      if (
        !canonical ||
        !Array.isArray(canonical.items) ||
        !Number.isSafeInteger(canonical.revision)
      ) {
        return { error: new Error('Invalid ordering response') }
      }

      if (!sameOrder(current, canonical.items)) {
        conflicted = true
        return { error: null }
      }

      const result = await mutations.applyItemOrder(
        list.id,
        crypto.randomUUID(),
        canonical.revision,
        desired.map(item => item.id),
        movedId,
      )

      if (result.error) return result

      if (result.data?.status === 'conflict') {
        conflicted = true
        return { error: null }
      }

      if (
        result.data?.status !== 'applied' &&
        result.data?.status !== 'already_applied'
      ) {
        return { error: new Error('Unconfirmed reorder') }
      }

      return { error: null }
    }, async isCurrent => {
      await openOnlineList(list.id, true)

      if (isCurrent() && conflicted) {
        setMessage(feedback('List order changed elsewhere. Please try again', 'warning'))
      }
    })
  }

  async function setAllItemsCompleted(completed: boolean) {
    const list = selectedSnapshot?.list
    const items = (selectedSnapshot?.items ?? []).filter(
      item => item.deleted_at === null && item.completed !== completed,
    )

    if (!list || !items.length) return

    let changed: mutations.BulkCompletionItem[] = []

    await runMutation(
      completed ? 'Could not check items' : 'Could not uncheck items',
      async () => {
        const result = await mutations.setItemsCompleted(items, completed)

        if (!result.error) {
          changed = result.data ?? []
        }

        return { error: result.error }
      },
      async isCurrent => {
        if (isCurrent() && changed.length) {
          setCompletionUndo({
            listId: list.id,
            completed,
            items: changed,
          })
        }

        await openOnlineList(list.id, true)
      },
    )
  }

  async function undoBulkCompletion() {
    const undo = completionUndo
    const list = selectedSnapshot?.list

    if (!undo || !list || undo.listId !== list.id) return

    let restored = 0

    await runMutation('Could not undo completion change', async () => {
      const result = await mutations.undoBulkCompletion(
        undo.items,
        undo.completed,
      )

      restored = result.restored.length
      return { error: result.error }
    }, async isCurrent => {
      await openOnlineList(list.id, true)

      if (!isCurrent()) return

      if (restored === undo.items.length) {
        setMessage(feedback('Completion change undone', 'success'))
      } else if (restored === 0) {
        setMessage(feedback('Items have changed since the original operation', 'warning'))
      } else {
        setMessage(feedback(`${restored} of ${undo.items.length} items restored; changed items left untouched`, 'warning'))
      }
    })
  }

  const originalEditedItem = useRef<{
    id: string
    description: string
    quantity: string
  } | null>(null)

  function startEditingItem(item: OnlineItemSnapshot, focus: 'description' | 'quantity') {
    if (mutationGate.current.isBusy()) return
    originalEditedItem.current = {
      id: item.id,
      description: item.description,
      quantity: item.quantity === null ? '1' : String(item.quantity),
    }
    setEditingItemId(item.id)
    setEditingFocus(focus)
    setEditDescription(item.description)
    setEditQuantity(item.quantity === null ? '1' : String(item.quantity))
    setMessage(null)
  }

  function cancelEditingItem() {
    originalEditedItem.current = null
    setEditingItemId(null)
    setEditDescription('')
    setEditQuantity('1')
  }

  async function saveEditedItem(item: OnlineItemSnapshot) {
    const description = editDescription.trim()
    if (!description) return
    const original = originalEditedItem.current
    if (!original || original.id !== item.id) return

    const changes: Partial<Pick<OnlineItemSnapshot, 'description' | 'quantity'>> = {}

    if (description !== original.description.trim()) {
      changes.description = description
    }

    if (selectedSnapshot?.list?.kind === 'SHOPPING') {
      const quantity = normaliseQuantity(editQuantity)

      if (quantity !== normaliseQuantity(original.quantity)) {
        changes.quantity = quantity
      }
    }

    if (Object.keys(changes).length === 0) {
      cancelEditingItem()
      return
    }

    await runMutation('Could not save item', () => mutations.updateItems([item], changes), async () => {
      cancelEditingItem()
      await openOnlineList(item.list_id, true)
    })
  }

  async function deleteOnlineItem(item: OnlineItemSnapshot) {
    await runMutation('Could not delete item', () => mutations.deleteItem(item.id), async () => {
      if (editingItemId === item.id) cancelEditingItem()
      await openOnlineList(item.list_id, true)
    })
  }

  async function deleteSelectedOnlineItems() {
    const list = selectedSnapshot?.list

    const items = (selectedSnapshot?.items ?? []).filter(
      item => item.deleted_at === null && item.completed,
    )

    if (
      !session ||
      !list ||
      !items.length ||
      mutationGate.current.isBusy()
    ) return

    const accountId = session.user.id
    const generation = getAccountGeneration()

    if (!isCurrentAccount(accountId, generation)) return

    const noun = items.length === 1 ? 'item' : 'items'

    if (!window.confirm(
      `Delete ${items.length} selected ${noun} from "${list.name}"?`
    )) return

    let confirmed = 0

    await runMutation(
      'Could not delete selected items',
      async () => {
        const result = await mutations.deleteSelectedItems(
          items,
          () => isCurrentAccount(accountId, generation),
        )

        confirmed = result.confirmed

        // Refresh even when some requests could not be confirmed.
        return { error: null }
      },
      async isCurrent => {
        cancelEditingItem()
        await openOnlineList(list.id, true)

        if (!isCurrent()) return

        if (confirmed === items.length) {
          setMessage(feedback(
            `${confirmed} ${noun} deleted`,
            'success',
          ))
        } else {
          setMessage(feedback(
            `Confirmed deletion of ${confirmed} of ${items.length} selected items. Check the refreshed list`,
            'warning',
          ))
        }
      },
    )
  }

  async function deleteAllOnlineItems() {
    const list = selectedSnapshot?.list
    const items = (selectedSnapshot?.items ?? []).filter(item => item.deleted_at === null)
    if (!list || !items.length || mutationGate.current.isBusy()) return
    if (!window.confirm(`Delete all ${items.length} ${items.length === 1 ? 'item' : 'items'} from "${list.name}"?`)) return
    await runMutation('Could not delete items', () => mutations.deleteAllItems(list.id), async () => {
      cancelEditingItem()
      await openOnlineList(list.id, true)
    })
  }

  async function deleteOnlineList() {
    const list = selectedSnapshot?.list
    if (!session || !list || mutationGate.current.isBusy()) return

    if (!onlineLists.some(entry => entry.id === list.id && entry.role === 'owner')) return

    if (!window.confirm(`Delete "${list.name}" and all its items? This will also remove access for anyone sharing this list.`)) return

    const account = session.user.id

    await runMutation('Could not delete list', () => mutations.deleteList(list.id), async () => {
      closeOnlineList()
      await reconcileAccount(account)
    })
  }

  async function leaveOnlineList() {
    const list = selectedSnapshot?.list
    if (!session || !list || mutationGate.current.isBusy()) return

    if (!onlineLists.some(entry => entry.id === list.id && entry.role === 'member')) return

    if (!window.confirm(`Leave "${list.name}"? You will need another invitation to regain access.`)) return

    const account = session.user.id

    await runMutation('Could not leave list', () => mutations.leaveList(list.id), async () => {
      closeOnlineList()
      await reconcileAccount(account)
    })
  }

  async function addOnlineItem() {
    const list = selectedSnapshot?.list
    const description = newItemDescription.trim()
    if (!list || !description) return
    const quantity = list.kind === 'SHOPPING' ? normaliseQuantity(newItemQuantity) : null
    const items = (selectedSnapshot.items ?? []).filter(item => item.deleted_at === null)
    const position = (items.length ? Math.min(...items.map(item => item.position)) : 10) - 10
    await runMutation('Could not add item', () => mutations.addItem(list.id, description, quantity, position), async () => {
      setNewItemDescription('')
      if (list.kind === 'SHOPPING') setNewItemQuantity('1')
      await openOnlineList(list.id, true)
    })
  }

  if (!authReady || !session) {
    return <AuthPanel {...auth} invitationSignIn={invitationLink !== null} />
  }

  if (profileSetup.status === 'loading') {
    return (
      <main className="app-shell">
        <section className="auth-panel">
          <h1>GoListGo</h1>
          <p className="secondary">Loading your account</p>
        </section>
      </main>
    )
  }

  if (profileSetup.status === 'error') {
    return (
      <main className="app-shell">
        <section className="auth-panel">
          <h1>GoListGo</h1>
          <p className="message">Could not load your profile</p>
          <button type="button" onClick={profileSetup.retry}>
            Retry
          </button>
          <button
            type="button"
            className="secondary-button"
            disabled={busy}
            onClick={() => void signOut()}
          >
            Sign out
          </button>
        </section>
      </main>
    )
  }

  if (profileSetup.status === 'required') {
    return (
      <ProfileSetup
        key={`${session.user.id}:${accountEpoch}`}
        accountId={session.user.id}
        email={session.user.email ?? ''}
        getAccountGeneration={getAccountGeneration}
        isCurrentAccount={isCurrentAccount}
        onComplete={profileSetup.complete}
        signOut={signOut}
        authBusy={busy}
      />
    )
  }

  const invitationCount = invitationState.invitations.length

  const hasInvitationContent = Boolean(
    invitationLink ||
    invitationCount ||
    invitationState.loadError ||
    invitationState.actionError ||
    invitationState.busy
  )

  const showInvitations =
    !listNotificationLink &&
    hasInvitationContent &&
    invitationView !== false &&
    !selectedSnapshot?.list &&
    (
      invitationView === true ||
      invitationLink !== null ||
      (!listsLoading && onlineLists.length === 0)
    )

  function openInvitations() {
    showMyLists()
    setInvitationView(true)
  }

  let workspace = null

  if (supportOpen) {
    workspace = (
      <Support
        key={`${session.user.id}:${accountEpoch}`}
        accountId={session.user.id}
        getAccountGeneration={getAccountGeneration}
        isCurrentAccount={isCurrentAccount}
        unreadCounts={supportUnread.counts}
        refreshCycle={supportUnread.refreshCycle}
        onUnreadChanged={supportUnread.refresh}
        onDone={() => setSupportOpen(false)}
      />
    )
  } else if (accountSettingsOpen) {
    workspace = (
      <AccountSettings
        key={`${session.user.id}:${accountEpoch}`}
        accountId={session.user.id}
        email={session.user.email ?? ''}
        getAccountGeneration={getAccountGeneration}
        isCurrentAccount={isCurrentAccount}
        onDone={() => setAccountSettingsOpen(false)}
        deleteAccount={deleteAccount}
      />
    )
  } else if (blockedSendersOpen) {
    workspace = (
      <BlockedSenders
        key={`${session.user.id}:${accountEpoch}`}
        accountId={session.user.id}
        accountRevision={accountRevision}
        getAccountGeneration={getAccountGeneration}
        isCurrentAccount={isCurrentAccount}
        onDone={() => setBlockedSendersOpen(false)}
      />
    )
  } else if (showInvitations) {
    workspace = (
      <PendingInvitations
        key={`${session.user.id}:${accountEpoch}`}
        {...invitationState}
        invitationLink={invitationLink}
        dismissInvitationLink={dismissInvitationLink}
        onDone={showMyLists}
      />
    )
  } else if (selectedSnapshot?.list) {
    const list = selectedSnapshot.list
    const isOwner = onlineLists.some(entry => entry.id === list.id && entry.role === 'owner')
    if (sharingOpen && isOwner) {
      workspace = <OwnerSharing
        key={`${session.user.id}:${list.id}`}
        accountId={session.user.id}
        listId={list.id}
        listName={list.name}
        getAccountGeneration={getAccountGeneration}
        isCurrentAccount={isCurrentAccount}
        accountRevision={accountRevision}
        onDone={() => setSharingOpen(false)}
      />
    } else {
      workspace = (
      <OpenList
        key={`${session.user.id}:${accountEpoch}:${list.id}`}
        selectedSnapshot={{ ...selectedSnapshot, list: selectedSnapshot.list }}
        onlineLists={onlineLists}

        editingListName={editingListName}
        editListName={editListName}
        mutationBusy={mutationBusy}
        setEditListName={setEditListName}
        cancelListRenameRef={cancelListRenameRef}
        saveEditedListName={saveEditedListName}
        cancelEditingListName={cancelEditingListName}
        startEditingListName={startEditingListName}
        closeOnlineList={closeOnlineList}
        onSharing={isOwner ? () => setSharingOpen(true) : undefined}
        onNotifyMembers={notifyCurrentListMembers}
        onDeleteList={isOwner ? deleteOnlineList : undefined}
        onLeave={onlineLists.some(entry => entry.id === list.id && entry.role === 'member')
          ? leaveOnlineList : undefined}
        addOnlineItem={addOnlineItem}
        newItemQuantity={newItemQuantity}
        setNewItemQuantity={setNewItemQuantity}
        newItemDescription={newItemDescription}
        setNewItemDescription={setNewItemDescription}
        snapshotLoading={snapshotLoading}
        setAllItemsCompleted={setAllItemsCompleted}
        completionUndoMessage={
          completionUndo?.listId === selectedSnapshot.list.id
            ? `${completionUndo.items.length} ${completionUndo.items.length === 1 ? 'item' : 'items'} ${completionUndo.completed ? 'checked' : 'unchecked'}`
            : null
        }
        undoBulkCompletion={undoBulkCompletion}
        dismissCompletionUndo={() => setCompletionUndo(null)}
        reorderOnlineItems={reorderOnlineItems}
        deleteSelectedOnlineItems={deleteSelectedOnlineItems}
        deleteAllOnlineItems={deleteAllOnlineItems}
        isMutationBusy={() => mutationGate.current.isBusy()}
        editingItemId={editingItemId}
        cancelEditingItem={cancelEditingItem}
        updateOnlineItem={updateOnlineItem}
        editQuantity={editQuantity}
        editingFocus={editingFocus}
        setEditQuantity={setEditQuantity}
        editDescription={editDescription}
        setEditDescription={setEditDescription}
        saveEditedItem={saveEditedItem}
        startEditingItem={startEditingItem}
        deleteOnlineItem={deleteOnlineItem}
        openOnlineList={openOnlineList}
        message={message}
      />
      )
    }
  }

  function showMyLists() {
    dismissListNotificationLink()
    setInvitationView(false)
    setSupportOpen(false)
    setAccountSettingsOpen(false)
    setBlockedSendersOpen(false)
    setSharingOpen(false)
    closeOnlineList()
  }

  return (
    <div className="workspace-shell">
      <header className="workspace-header">
        <button type="button" className="workspace-brand" onClick={showMyLists}>
          <svg viewBox="0 0 28 28" width="28" height="28" fill="none" aria-hidden="true">
            <path d="m3 6 2 2 4-4M3 14l2 2 4-4M3 22l2 2 4-4M13 6h12M13 14h12M13 22h12" stroke="currentColor" strokeWidth="2" strokeLinecap="round" strokeLinejoin="round" />
          </svg>
          <span>GoListGo</span>
        </button>
        <div className="workspace-account-controls">
          <ActionMenu
            key={`${session.user.id}:${accountEpoch}`}
            label="Account"
            icon="account"
            unreadCount={supportUnread.total}
            disabled={busy || mutationBusy || listCreating || snapshotLoading}
            actions={[
              {
                label: 'Account settings',
                onSelect: () => {
                  setSupportOpen(false)
                  setBlockedSendersOpen(false)
                  setAccountSettingsOpen(true)
                },
              },
              {
                label: 'Blocked senders',
                onSelect: () => {
                  setSupportOpen(false)
                  setAccountSettingsOpen(false)
                  setBlockedSendersOpen(true)
                },
              },
              {
                label: 'Refresh lists',
                onSelect: () => void reconcileAccount(session.user.id),
              },
              {
                label: 'Support',
                unreadCount: supportUnread.total,
                onSelect: () => {
                  setAccountSettingsOpen(false)
                  setBlockedSendersOpen(false)
                  setSharingOpen(false)
                  setSupportOpen(true)
                },
              },
              {
                label: 'Sign out',
                onSelect: () => void signOut(),
              },
            ]}
          />
        </div>
      </header>
      <div className={`workspace-body${workspace ? ' workspace-has-selection' : ''}`}>
        <aside className="workspace-sidebar" aria-label="My lists">
      <MyLists
        selectedListId={
          accountSettingsOpen || blockedSendersOpen || supportOpen
            ? undefined
            : selectedSnapshot?.list?.id
        }
        invitations={hasInvitationContent ? (
          <button
            type="button"
            className="secondary-button compact-button invitation-navigation"
            aria-current={
              showInvitations &&
              !supportOpen &&
              !accountSettingsOpen &&
              !blockedSendersOpen
                ? 'page'
                : undefined
            }
            disabled={busy || mutationBusy || listCreating}
            onClick={openInvitations}
          >
            Invitations{invitationCount > 0 ? ` (${invitationCount})` : ''}
          </button>
        ) : null}
        listsLoading={listsLoading}
        listCreating={listCreating}
        setCreatingList={setCreatingList}
        setMessage={setMessage}
        creatingList={creatingList}
        createOnlineList={createOnlineList}
        newListName={newListName}
        setNewListName={setNewListName}
        newListKind={newListKind}
        setNewListKind={setNewListKind}
        onlineLists={onlineLists}
        reorderPersonalLists={reorderPersonalLists}
        snapshotLoading={snapshotLoading || mutationBusy || busy}
        openOnlineList={async id => {
          dismissListNotificationLink()
          setInvitationView(false)
          setSupportOpen(false)
          setAccountSettingsOpen(false)
          setBlockedSendersOpen(false)
          setSharingOpen(false)
          await openOnlineList(id)
        }}

        authMessage={authMessage}
        message={workspace ? null : message}
      />
        </aside>
        <div className="workspace-content" role="region" aria-label="Working area">
          {workspace ?? (
            listNotificationLink ? (
              <div className="workspace-empty">
                <h1>Shared list</h1>
                <p>{
                  !listNotificationLink.id
                    ? 'This list link is invalid'
                    : listsLoading || snapshotLoading
                      ? 'Opening shared list'
                      : 'Could not open this list. Check that you are signed in with the correct account'
                }</p>
                {listNotificationLink.id && (
                  <button
                    type="button"
                    disabled={listsLoading || snapshotLoading || busy}
                    onClick={() => setListLinkRetry(value => value + 1)}
                  >
                    Retry
                  </button>
                )}
                <button
                  type="button"
                  className="secondary-button"
                  onClick={dismissListNotificationLink}
                >
                  Dismiss
                </button>
              </div>
            ) : (
            <div className="workspace-empty">
              <h1>My lists</h1>
              <p>{listsLoading ? 'Loading lists' : onlineLists.length ? 'Select a list to get started' : 'Create a list to get started'}</p>
            </div>
            )
          )}
        </div>
      </div>
    </div>
  )
}

export default App
