import type { Dispatch, ReactNode, SetStateAction } from 'react'
import type { Session } from '@supabase/supabase-js'
import type { OnlineList } from './types'
import { OnlineListName } from './OnlineListName'
import { listKindLabel } from './listKindLabel'

type MyListsProps = {
  session: Session
  invitations: ReactNode
  onBlockedSenders: () => void
  listsLoading: boolean
  listCreating: boolean
  setCreatingList: Dispatch<SetStateAction<boolean>>
  setMessage: (value: string) => void
  creatingList: boolean
  loadOnlineLists: (id: string) => Promise<void>
  createOnlineList: () => Promise<void>
  newListName: string
  setNewListName: (value: string) => void
  newListKind: string
  setNewListKind: (value: string) => void
  onlineLists: OnlineList[]
  snapshotLoading: boolean
  openOnlineList: (id: string, refreshOnly?: boolean) => Promise<void>
  busy: boolean
  signOut: () => Promise<void>
  authMessage: string
  message: string
}

export function MyLists({
  session,
  invitations,
  onBlockedSenders,
  listsLoading,
  listCreating,
  setCreatingList,
  setMessage,
  creatingList,
  loadOnlineLists,
  createOnlineList,
  newListName,
  setNewListName,
  newListKind,
  setNewListKind,
  onlineLists,
  snapshotLoading,
  openOnlineList,
  busy,
  signOut,
  authMessage,
  message,
}: MyListsProps) {
  return (
    <main className="app-shell">
      <section className="auth-panel list-panel">
        <h1>GoListGo</h1>
        <p className="secondary signed-in">
          Signed in as {session.user.email}
        </p>

        {invitations}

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
                      {listKindLabel(list.kind)}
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

        <div className="sharing-navigation">
          <button
            type="button"
            className="secondary-button compact-button"
            disabled={busy || listCreating || snapshotLoading}
            onClick={onBlockedSenders}
          >
            Blocked senders
          </button>

          <button
            type="button"
            className="secondary-button compact-button"
            disabled={busy}
            onClick={() => void signOut()}
          >
            Sign out
          </button>
        </div>

        {(authMessage || message) && (
          <p className="message">{authMessage || message}</p>
        )}
      </section>
    </main>
  )
}
