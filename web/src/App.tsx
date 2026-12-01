import { useCallback, useRef, useState } from 'react'
import { AuthPanel } from './auth/AuthPanel'
import * as mutations from './lists/mutations'
import { createMutationGate, normaliseQuantity } from './lists/mutationSupport'
import { useOnlineLists } from './lists/useOnlineLists'
import type { OnlineItemSnapshot } from './lists/types'
import './App.css'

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
  const [message, setMessage] = useState('')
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
    setListCreating(false)
    setCreatingList(false)
    setNewListName('')
    setNewListKind('TODO')
  }, [])

  const {
    auth, onlineLists, listsLoading, selectedSnapshot, snapshotLoading,
    closeOnlineList, loadOnlineLists, openOnlineList,
    getAccountGeneration, isCurrentAccount,
  } = useOnlineLists(resetListEditing, resetAccountUi, setMessage)
  const { session, authReady, busy, signOut, message: authMessage } = auth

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

  function startEditingItem(item: OnlineItemSnapshot, focus: 'description' | 'quantity') {
    if (mutationGate.current.isBusy()) return
    setEditingItemId(item.id)
    setEditingFocus(focus)
    setEditDescription(item.description)
    setEditQuantity(item.quantity === null ? '1' : String(item.quantity))
    setMessage('')
  }

  function cancelEditingItem() {
    setEditingItemId(null)
    setEditDescription('')
    setEditQuantity('1')
  }

  async function saveEditedItem(item: OnlineItemSnapshot) {
    const description = editDescription.trim()
    if (!description) return
    const quantity = selectedSnapshot?.list?.kind === 'SHOPPING' ? normaliseQuantity(editQuantity) : item.quantity
    await runMutation('Could not save item', () => mutations.updateItems([item], { description, quantity }), async () => {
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
                      disabled={mutationBusy}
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
                    disabled={mutationBusy}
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
                disabled={mutationBusy}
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
              disabled={mutationBusy}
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
                mutationBusy || snapshotLoading ||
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
                disabled={mutationBusy || !hasCompletedItems || snapshotLoading}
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
                disabled={mutationBusy || snapshotLoading}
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
                      !mutationGate.current.isBusy() &&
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
                    disabled={mutationBusy}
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
                          disabled={mutationBusy}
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
                        disabled={mutationBusy}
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
                        disabled={mutationBusy || editDescription.trim().length === 0}
                        onClick={() => {
                          void saveEditedItem(item)
                        }}
                      >
                        Save
                      </button>

                      <button
                        type="button"
                        className="secondary-button compact-button item-edit-action"
                        disabled={mutationBusy}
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
                          disabled={mutationBusy}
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
                        disabled={mutationBusy}
                        onClick={() => {
                          startEditingItem(item, 'description')
                        }}
                      >
                        {item.description}
                      </button>

                      <button
                        type="button"
                        className="secondary-button compact-button item-delete-button"
                        disabled={mutationBusy}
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

          {(authMessage || message) && (
            <p className="message">{authMessage || message}</p>
          )}
        </section>
      </main>
    )
  }

  return <AuthPanel {...auth} />
}

export default App