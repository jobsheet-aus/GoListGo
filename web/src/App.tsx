import { useCallback, useRef, useState } from 'react'
import { AuthPanel } from './auth/AuthPanel'
import * as mutations from './lists/mutations'
import { createMutationGate, normaliseQuantity } from './lists/mutationSupport'
import { useOnlineLists } from './lists/useOnlineLists'
import type { OnlineItemSnapshot } from './lists/types'
import { OpenList } from './lists/OpenList'
import { MyLists } from './lists/MyLists'
import { PendingInvitations } from './sharing/PendingInvitations'
import { useInvitations } from './sharing/useInvitations'
import { readInvitationLink } from './sharing/invitationLink'
import { OwnerSharing } from './sharing/OwnerSharing'
import { BlockedSenders } from './sharing/BlockedSenders'
import './App.css'

function App() {
  const [message, setMessage] = useState('')
  const [sharingOpen, setSharingOpen] = useState(false)
  const [blockedSendersOpen, setBlockedSendersOpen] = useState(false)
  const [invitationLink, setInvitationLink] = useState(() =>
    readInvitationLink(window.location.pathname, window.location.search))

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
  const [creatingList, setCreatingList] = useState(false)
  const [newListName, setNewListName] = useState('')
  const [newListKind, setNewListKind] = useState('TODO')
  const [listCreating, setListCreating] = useState(false)
  const cancelListRenameRef = useRef(false)
  const resetListEditing = useCallback(() => {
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
    setBlockedSendersOpen(false)
    setListCreating(false)
    setCreatingList(false)
    setNewListName('')
    setNewListKind('TODO')
  }, [])

  const {
    auth, onlineLists, listsLoading, selectedSnapshot, snapshotLoading,
    closeOnlineList, loadOnlineLists, openOnlineList,
    getAccountGeneration, isCurrentAccount, accountRevision, accountEpoch, reconcileAccount,
  } = useOnlineLists(resetListEditing, resetAccountUi, setMessage)
  const { session, authReady, busy, signOut, message: authMessage } = auth
  const invitationState = useInvitations({
    accountId: session?.user.id ?? null,
    accountEpoch, accountRevision, getAccountGeneration, isCurrentAccount, loadOnlineLists,
  })

  // One write at a time in the current view; navigation invalidates its UI result.
  async function runMutation(
    failureMessage: string,
    write: () => PromiseLike<{ error: unknown }>,
    afterSave: (isCurrent: () => boolean) => Promise<void>,
  ) {
    if (!session) return
    const account = session.user.id
    const generation = getAccountGeneration()
    if (!isCurrentAccount(account, generation)) return
    const gate = mutationGate.current
    const ticket = gate.acquire()
    if (!ticket) return
    const isCurrent = () => gate.isCurrent(ticket) && isCurrentAccount(account, generation)
    setMutationBusy(true)
    setMessage('')
    let saved = false
    try {
      const { error } = await write()
      if (!isCurrent()) return
      if (error) {
        setMessage(failureMessage)
        return
      }
      saved = true
      await afterSave(isCurrent)
    } catch {
      if (isCurrent()) setMessage(saved ? 'Saved, but could not refresh' : failureMessage)
    } finally {
      if (gate.release(ticket) && isCurrentAccount(account, generation)) {
        setMutationBusy(false)
        setListCreating(false)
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
      setNewListKind('TODO')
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
    setMessage('')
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

  async function uncheckAllItems() {
    const list = selectedSnapshot?.list
    const items = (selectedSnapshot?.items ?? []).filter(item => item.deleted_at === null && item.completed)
    if (!list || !items.length) return
    await runMutation('Could not uncheck items', () => mutations.updateItems(items, { completed: false }), async () => {
      await openOnlineList(list.id, true)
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
    setMessage('')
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

  if (!authReady) {
    return <AuthPanel {...auth} />
  }

  if (session && blockedSendersOpen) {
    return (
      <BlockedSenders
        key={`${session.user.id}:${accountEpoch}`}
        accountId={session.user.id}
        accountRevision={accountRevision}
        getAccountGeneration={getAccountGeneration}
        isCurrentAccount={isCurrentAccount}
        onDone={() => setBlockedSendersOpen(false)}
      />
    )
  }

  if (session && selectedSnapshot?.list) {
    const list = selectedSnapshot.list
    const isOwner = onlineLists.some(entry => entry.id === list.id && entry.role === 'owner')
    if (sharingOpen && isOwner) {
      return <OwnerSharing
        key={`${session.user.id}:${list.id}`}
        accountId={session.user.id}
        listId={list.id}
        listName={list.name}
        getAccountGeneration={getAccountGeneration}
        isCurrentAccount={isCurrentAccount}
        accountRevision={accountRevision}
        onDone={() => setSharingOpen(false)}
      />
    }
    return (
      <OpenList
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
        onLeave={onlineLists.some(entry => entry.id === list.id && entry.role === 'member')
          ? leaveOnlineList : undefined}
        addOnlineItem={addOnlineItem}
        newItemQuantity={newItemQuantity}
        setNewItemQuantity={setNewItemQuantity}
        newItemDescription={newItemDescription}
        setNewItemDescription={setNewItemDescription}
        snapshotLoading={snapshotLoading}
        uncheckAllItems={uncheckAllItems}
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

  if (session) {
    return (
      <MyLists
        session={session}
        onBlockedSenders={() => setBlockedSendersOpen(true)}
        invitations={(
          <PendingInvitations
            key={session.user.id}
            {...invitationState}
            invitationLink={invitationLink}
            dismissInvitationLink={dismissInvitationLink}
          />
        )}
        listsLoading={listsLoading}
        listCreating={listCreating}
        setCreatingList={setCreatingList}
        setMessage={setMessage}
        creatingList={creatingList}
        loadOnlineLists={reconcileAccount}
        createOnlineList={createOnlineList}
        newListName={newListName}
        setNewListName={setNewListName}
        newListKind={newListKind}
        setNewListKind={setNewListKind}
        onlineLists={onlineLists}
        snapshotLoading={snapshotLoading}
        openOnlineList={openOnlineList}
        busy={busy}
        signOut={signOut}
        authMessage={authMessage}
        message={message}
      />
    )
  }

  return <AuthPanel {...auth} invitationSignIn={invitationLink !== null} />
}

export default App
