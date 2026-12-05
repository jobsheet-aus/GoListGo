import { Feedback } from '../components/Feedback'
import type { FeedbackMessage } from '../feedback'
import type { Dispatch, ReactNode, SetStateAction } from 'react'
import type { OnlineList } from './types'
import { listKindLabel } from './listKindLabel'
import { DragHandle } from '../components/DragHandle'

type MyListsProps = {
  selectedListId?: string
  invitations: ReactNode

  listsLoading: boolean
  listCreating: boolean
  setCreatingList: Dispatch<SetStateAction<boolean>>
  setMessage: (value: FeedbackMessage | null) => void
  creatingList: boolean

  createOnlineList: () => Promise<void>
  newListName: string
  setNewListName: (value: string) => void
  newListKind: string
  setNewListKind: (value: string) => void
  onlineLists: OnlineList[]
  reorderPersonalLists: (movedId: string, targetId: string) => Promise<void>
  snapshotLoading: boolean
  openOnlineList: (id: string, refreshOnly?: boolean) => Promise<void>

  authMessage: FeedbackMessage | null
  message: FeedbackMessage | null
}

export function MyLists({

  selectedListId,
  invitations,

  listsLoading,
  listCreating,
  setCreatingList,
  setMessage,
  creatingList,

  createOnlineList,
  newListName,
  setNewListName,
  newListKind,
  setNewListKind,
  onlineLists,
  reorderPersonalLists,
  snapshotLoading,
  openOnlineList,

  authMessage,
  message,
}: MyListsProps) {
  return (
    <div className="sidebar-panel auth-panel">

        {invitations}

        <div className="online-lists">
          <div className="online-lists-heading">
            <h2>My lists</h2>

            <div className="online-lists-actions">
              <button
                type="button"
                className="secondary-button compact-button new-list-button"
                aria-label={creatingList ? 'Cancel new list' : 'New list'}
                title={creatingList ? 'Cancel new list' : 'New list'}
                aria-expanded={creatingList}
                disabled={listsLoading || listCreating}
                onClick={() => {
                  setCreatingList((current) => !current)
                  setMessage(null)
                }}
              >
                <svg width="18" height="18" viewBox="0 0 24 24" fill="none" aria-hidden="true">
                  <path
                    d={creatingList ? 'M6 6l12 12M18 6L6 18' : 'M12 5v14M5 12h14'}
                    stroke="currentColor"
                    strokeWidth="2"
                    strokeLinecap="round"
                  />
                </svg>
              </button>


            </div>
          </div>

          {creatingList && (
            <form
              className="new-list-form"
              autoComplete="off"
              onSubmit={(event) => {
                event.preventDefault()
                void createOnlineList()
              }}
            >
              <input
                type="text"
                aria-label="List name"
                placeholder="List name"
                autoComplete="off"
                enterKeyHint="done"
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
                <option value="DISCUSSION">Discussion</option>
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
                <div
                  key={list.id}
                  className="sidebar-reorder-row"
                  data-reorder-id={list.id}
                  data-reorder-group="personal-lists"
                >
                  <DragHandle
                    id={list.id}
                    label={list.name}
                    group="personal-lists"
                    disabled={listsLoading || listCreating || snapshotLoading || onlineLists.length < 2}
                    onMove={(movedId, targetId) => void reorderPersonalLists(movedId, targetId)}
                  />
                <button
                  type="button"
                  className={`online-list-row${list.id === selectedListId ? ' selected' : ''}`}
                  aria-current={list.id === selectedListId ? 'true' : undefined}
                  disabled={snapshotLoading}
                  onClick={() => void openOnlineList(list.id)}
                >
                  <div>
                    <strong>
                      {list.name}
                    </strong>
                    <span className="list-row-kind">
                      {listKindLabel(list.kind)}
                    </span>
                  </div>

                  {list.role !== 'owner' && (
                    <span className="list-role" title="Shared with you" aria-label="Shared with you">
                      <svg width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.5" strokeLinecap="round" strokeLinejoin="round" aria-hidden="true">
                        <path d="M16 21v-2a4 4 0 0 0-4-4H6a4 4 0 0 0-4 4v2" />
                        <circle cx="9" cy="7" r="4" />
                        <path d="M22 21v-2a4 4 0 0 0-3-3.87M16 3.13a4 4 0 0 1 0 7.75" />
                      </svg>
                    </span>
                  )}
                </button>
                </div>
              ))}
            </div>
          )}
        </div>

        {(authMessage || message) && (
          <Feedback message={authMessage || message} />
        )}
    </div>
  )
}
