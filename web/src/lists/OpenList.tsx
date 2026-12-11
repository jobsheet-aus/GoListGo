import { Feedback } from '../components/Feedback'
import type { FeedbackMessage } from '../feedback'
import { useEffect, useRef } from 'react'
import type { RefObject } from 'react'
import type { OnlineList, OnlineItemSnapshot, OnlineListSnapshot, ListSyncSnapshot } from './types'
import { listKindLabel } from './listKindLabel'
import { ActionMenu } from '../components/ActionMenu'
import { DragHandle } from '../components/DragHandle'
import { useAnimatedItemPlacement } from './useAnimatedItemPlacement'

type OpenListProps = {
  selectedSnapshot: ListSyncSnapshot & { list: OnlineListSnapshot }
  onlineLists: OnlineList[]
  editingListName: boolean
  editListName: string
  mutationBusy: boolean
  setEditListName: (value: string) => void
  cancelListRenameRef: RefObject<boolean>
  saveEditedListName: () => Promise<void>
  cancelEditingListName: () => void
  startEditingListName: () => void
  closeOnlineList: () => void
  onSharing?: () => void
  onNotifyMembers: () => Promise<void>
  onDeleteList?: () => Promise<void>
  onLeave?: () => Promise<void>
  addOnlineItem: () => Promise<void>
  newItemQuantity: string
  setNewItemQuantity: (value: string) => void
  newItemDescription: string
  setNewItemDescription: (value: string) => void
  snapshotLoading: boolean
  setAllItemsCompleted: (completed: boolean) => Promise<void>
  completionUndoMessage: string | null
  undoBulkCompletion: () => Promise<void>
  dismissCompletionUndo: () => void
  reorderOnlineItems: (movedId: string, targetId: string) => Promise<void>
  deleteSelectedOnlineItems: () => Promise<void>
  deleteAllOnlineItems: () => Promise<void>
  isMutationBusy: () => boolean
  editingItemId: string | null
  cancelEditingItem: () => void
  updateOnlineItem: (item: OnlineItemSnapshot, completed: boolean) => Promise<void>
  editQuantity: string
  editingFocus: 'description' | 'quantity'
  setEditQuantity: (value: string) => void
  editDescription: string
  setEditDescription: (value: string) => void
  saveEditedItem: (item: OnlineItemSnapshot) => Promise<void>
  startEditingItem: (item: OnlineItemSnapshot, focus: 'description' | 'quantity') => void
  deleteOnlineItem: (item: OnlineItemSnapshot) => Promise<void>
  openOnlineList: (id: string, refreshOnly?: boolean) => Promise<void>
  message: FeedbackMessage | null
}

export function OpenList({
  selectedSnapshot,
  onlineLists,
  editingListName,
  editListName,
  mutationBusy,
  setEditListName,
  cancelListRenameRef,
  saveEditedListName,
  cancelEditingListName,
  startEditingListName,
  closeOnlineList,
  onSharing,
  onNotifyMembers,
  onDeleteList,
  onLeave,
  addOnlineItem,
  newItemQuantity,
  setNewItemQuantity,
  newItemDescription,
  setNewItemDescription,
  snapshotLoading,
  setAllItemsCompleted,
  completionUndoMessage,
  undoBulkCompletion,
  dismissCompletionUndo,
  reorderOnlineItems,
  deleteSelectedOnlineItems,
  deleteAllOnlineItems,
  isMutationBusy,
  editingItemId,
  cancelEditingItem,
  updateOnlineItem,
  editQuantity,
  editingFocus,
  setEditQuantity,
  editDescription,
  setEditDescription,
  saveEditedItem,
  startEditingItem,
  deleteOnlineItem,
  openOnlineList,
  message,
}: OpenListProps) {
  const newItemInputRef = useRef<HTMLInputElement>(null)
  const pendingItemFocus = useRef(false)

  useEffect(() => {
    if (!mutationBusy && pendingItemFocus.current) {
      pendingItemFocus.current = false

      if (newItemDescription === '') {
        newItemInputRef.current?.focus()
      }
    }
  }, [mutationBusy, newItemDescription])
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

        return left.created_at.localeCompare(right.created_at) ||
          left.id.localeCompare(right.id)
      })

  const itemRowsRef = useAnimatedItemPlacement()

  const itemCount = activeItems.length

  const hasCompletedItems =
    activeItems.some((item) => item.completed)

  const allCompleted =
    itemCount > 0 && activeItems.every((item) => item.completed)

  const partiallyCompleted =
    hasCompletedItems && !allCompleted

  const masterCheckboxAction =
    allCompleted ? 'Uncheck all items' : 'Check all items'

  const currentListRole =
    onlineLists.find(
      (list) => list.id === selectedSnapshot.list?.id,
    )?.role

  const canRenameList =
    currentListRole === 'owner'

  return (
    <section className="auth-panel list-panel workspace-list">
        <div className="list-header">
          <div>
            <h1>
              {editingListName ? (
                <span className="list-name-with-status">
                  <input
                    type="text"
                    className="list-name-edit"
                    autoComplete="off"
                    enterKeyHint="done"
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

                </span>
              ) : canRenameList ? (
                <button
                  type="button"
                  className="list-name-button"
                  disabled={mutationBusy}
                  aria-label={`Rename ${selectedSnapshot.list.name}`}
                  onClick={startEditingListName}
                >
                  {selectedSnapshot.list.name}
                </button>
              ) : (
                selectedSnapshot.list.name
              )}
            </h1>
            <p className="secondary">
              {listKindLabel(selectedSnapshot.list.kind)}
              {' · '}
              {itemCount} {itemCount === 1 ? 'item' : 'items'}
            </p>
          </div>

          <div className="sharing-navigation">
            <ActionMenu
              key={selectedSnapshot.list.id}
              label="List actions"
              disabled={mutationBusy || snapshotLoading || editingListName || editingItemId !== null}
              actions={[
                ...(onSharing ? [{
                  label: 'Sharing',
                  onSelect: onSharing,
                }] : []),
                {
                  label: 'Notify members',
                  onSelect: () => void onNotifyMembers(),
                },
                ...(canRenameList ? [{
                  label: 'Rename list',
                  onSelect: startEditingListName,
                }] : []),
                {
                  label: 'Refresh',
                  onSelect: () => void openOnlineList(selectedSnapshot.list.id, true),
                },
                {
                  label: 'Check all',
                  disabled: itemCount === 0 || allCompleted,
                  onSelect: () => void setAllItemsCompleted(true),
                },
                {
                  label: 'Uncheck all',
                  disabled: !hasCompletedItems,
                  onSelect: () => void setAllItemsCompleted(false),
                },
                {
                  label: 'Delete selected',
                  disabled: !hasCompletedItems,
                  destructive: true,
                  onSelect: () => void deleteSelectedOnlineItems(),
                },
                {
                  label: 'Clear list',
                  disabled: itemCount === 0,
                  destructive: true,
                  onSelect: () => void deleteAllOnlineItems(),
                },
                ...(onDeleteList ? [{
                  label: 'Delete list',
                  destructive: true,
                  onSelect: () => void onDeleteList(),
                }] : []),
                ...(onLeave ? [{
                  label: 'Leave list',
                  destructive: true,
                  onSelect: () => void onLeave(),
                }] : []),
              ]}
            />
            <button type="button" className="secondary-button compact-button workspace-back" onClick={closeOnlineList}>My lists</button>
          </div>
        </div>

        <form
          className="item-entry-form"
          autoComplete="off"
          onSubmit={(event) => {
            event.preventDefault()
            pendingItemFocus.current = true
            void addOnlineItem()
          }}
        >
          {selectedSnapshot.list.kind === 'SHOPPING' && (
            <input
              type="text"
              inputMode="numeric"
              className="item-entry-quantity"
              autoComplete="off"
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
            ref={newItemInputRef}
            disabled={mutationBusy}
            aria-label="Item"
            placeholder="New item"
            autoComplete="off"
            enterKeyHint="done"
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
            <span className="drag-heading-spacer" aria-hidden="true" />
            <button
              type="button"
              role="checkbox"
              aria-checked={partiallyCompleted ? 'mixed' : allCompleted}
              className={`item-check item-check-button ${
                hasCompletedItems ? 'checked' : ''
              }`}
              aria-label="All items"
              title={masterCheckboxAction}
              disabled={mutationBusy || itemCount === 0 || snapshotLoading}
              onClick={() => {
                void setAllItemsCompleted(!allCompleted)
              }}
            >
              {allCompleted ? '✓' : partiallyCompleted ? '−' : ''}
            </button>

            {selectedSnapshot.list.kind === 'SHOPPING' && (
              <span className="item-heading-quantity">
                Qty
              </span>
            )}

            <span className="item-heading-description">
              Item
            </span>

            {completionUndoMessage && (
              <div className="undo-notice">
                <span role="status">{completionUndoMessage}</span>
                <button
                  type="button"
                  className="undo-action"
                  disabled={mutationBusy || snapshotLoading}
                  onClick={() => void undoBulkCompletion()}
                >
                  Undo
                </button>
                <button
                  type="button"
                  className="undo-dismiss"
                  aria-label="Dismiss undo"
                  title="Dismiss"
                  onClick={dismissCompletionUndo}
                >
                  <svg width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.8" strokeLinecap="round" aria-hidden="true">
                    <path d="m6 6 12 12M18 6 6 18" />
                  </svg>
                </button>
              </div>
            )}

          </div>
        )}

        {activeItems.length === 0 ? (
          <p className="secondary">
            No items
          </p>
        ) : (
          <div className="item-rows" ref={itemRowsRef}>
            {activeItems.map((item) => (
              <div
                key={item.id}
                data-reorder-id={item.id}
                data-reorder-group={`${selectedSnapshot.list.id}:${item.completed}`}
                className={`item-row ${
                  item.completed ? 'completed' : ''
                }`}
                onBlur={(event) => {
                  if (
                    !isMutationBusy() &&
                    editingItemId === item.id &&
                    !event.currentTarget.contains(event.relatedTarget)
                  ) {
                    cancelEditingItem()
                  }
                }}
              >
                <DragHandle
                  id={item.id}
                  label={item.description}
                  group={`${selectedSnapshot.list.id}:${item.completed}`}
                  disabled={mutationBusy || snapshotLoading || editingItemId !== null || editingListName}
                  onMove={(movedId, targetId) => void reorderOnlineItems(movedId, targetId)}
                />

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
                        autoComplete="off"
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
                      enterKeyHint="done"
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

                    <ActionMenu
                      label={`Actions for ${item.description}`}
                      disabled={mutationBusy}
                      actions={[
                        {
                          label: 'Edit',
                          onSelect: () => startEditingItem(item, 'description'),
                        },
                        {
                          label: 'Delete',
                          destructive: true,
                          onSelect: () => void deleteOnlineItem(item),
                        },
                      ]}
                    />
                  </>
                )}
              </div>
            ))}
          </div>
        )}

        {message && (
          <Feedback message={message} />
        )}
    </section>
  )
}
