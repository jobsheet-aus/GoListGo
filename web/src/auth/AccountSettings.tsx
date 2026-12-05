import { Feedback } from '../components/Feedback'
import { feedback, type FeedbackMessage } from '../feedback'
import { useEffect, useRef, useState } from 'react'
import {
  DISPLAY_NAME_MAX_LENGTH,
  loadDisplayName,
  requiresDisplayName,
  saveDisplayName,
} from './profileApi'

type Props = {
  accountId: string
  email: string
  getAccountGeneration: () => number
  isCurrentAccount: (account: string, generation: number) => boolean
  onDone: () => void
  deleteAccount: (accountId: string) => Promise<string | null>
}

export function AccountSettings({
  accountId,
  email,
  getAccountGeneration,
  isCurrentAccount,
  onDone,
  deleteAccount,
}: Props) {
  const [displayName, setDisplayName] = useState('')
  const [savedName, setSavedName] = useState('')
  const [loading, setLoading] = useState(true)
  const [loaded, setLoaded] = useState(false)
  const [busy, setBusy] = useState(false)
  const [message, setMessage] = useState<FeedbackMessage | null>(null)
  const [loadAttempt, setLoadAttempt] = useState(0)
  const [confirmDeletion, setConfirmDeletion] = useState(false)
  const [deleting, setDeleting] = useState(false)
  const [deletionMessage, setDeletionMessage] = useState('')
  const pending = useRef(false)
  const lifetime = useRef(0)

  useEffect(() => {
    const instance = ++lifetime.current
    const generation = getAccountGeneration()

    const current = () =>
      lifetime.current === instance &&
      isCurrentAccount(accountId, generation)

    void loadDisplayName(accountId).then(name => {
      if (!current()) return

      setDisplayName(name)
      setSavedName(name)
      setLoaded(true)
      setLoading(false)
    }).catch(() => {
      if (!current()) return

      setLoaded(false)
      setLoading(false)
      setMessage(feedback('Could not load account settings', 'error'))
    })

    return () => {
      lifetime.current = instance + 1
    }
  }, [
    accountId,
    email,
    getAccountGeneration,
    isCurrentAccount,
    loadAttempt,
  ])

  const trimmedName = displayName.trim()

  const canSave =
    loaded &&
    !loading &&
    !busy &&
    !deleting &&
    !confirmDeletion &&
    !requiresDisplayName(trimmedName) &&
    trimmedName !== savedName

  async function save() {
    if (!canSave || pending.current) return

    const generation = getAccountGeneration()
    const instance = lifetime.current

    const current = () =>
      lifetime.current === instance &&
      isCurrentAccount(accountId, generation)

    if (!current()) return

    pending.current = true
    setBusy(true)
    setMessage(null)

    try {
      const name = await saveDisplayName(accountId, trimmedName)

      if (current()) {
        setDisplayName(name)
        setSavedName(name)
        setMessage(feedback('Display name saved', 'success'))
      }
    } catch {
      if (current()) {
        setMessage(feedback('Could not save display name', 'error'))
      }
    } finally {
      pending.current = false

      if (current()) {
        setBusy(false)
      }
    }
  }

  async function permanentlyDeleteAccount() {
    if (!confirmDeletion || busy || pending.current) return

    const generation = getAccountGeneration()
    const instance = lifetime.current

    const current = () =>
      lifetime.current === instance &&
      isCurrentAccount(accountId, generation)

    if (!current()) return

    pending.current = true
    setDeleting(true)
    setDeletionMessage('')

    try {
      const error = await deleteAccount(accountId)

      if (current() && error) {
        setDeletionMessage(error)
      }
    } catch {
      if (current()) {
        setDeletionMessage('Could not confirm account deletion')
      }
    } finally {
      pending.current = false

      if (current()) {
        setDeleting(false)
      }
    }
  }

  function retry() {
    setLoading(true)
    setMessage(null)
    setLoadAttempt(previous => previous + 1)
  }

  return (
    <main className="app-shell">
      <section className="auth-panel list-panel account-settings">
        <div className="list-header">
          <h1>Account settings</h1>

          <button
            type="button"
            className="secondary-button compact-button"
            disabled={busy || deleting}
            onClick={onDone}
          >
            Done
          </button>
        </div>

        <div className="account-settings-field">
          <label>Email address</label>
          <p className="account-settings-email">{email}</p>
        </div>

        <form
          className="account-settings-form"
          onSubmit={event => {
            event.preventDefault()
            void save()
          }}
        >
          <div className="account-settings-field">
            <label htmlFor="account-display-name">Display name</label>

            <input
              id="account-display-name"
              type="text"
              autoComplete="nickname"
              maxLength={DISPLAY_NAME_MAX_LENGTH}
              value={displayName}
              disabled={loading || !loaded || busy || deleting || confirmDeletion}
              onChange={event => {
                setDisplayName(event.target.value)
                setMessage(null)
              }}
            />

            <p className="secondary">
              Your display name identifies you to people you share lists with.
            </p>
          </div>

          <div className="account-settings-actions">
            <button type="submit" disabled={!canSave}>
              {busy ? 'Saving' : 'Save changes'}
            </button>
          </div>
        </form>

        {loading && <p className="secondary">Loading account settings</p>}

        {!loading && !loaded && (
          <button
            type="button"
            className="secondary-button compact-button"
            onClick={retry}
          >
            Retry
          </button>
        )}

        {message && (
          <Feedback message={message} />
        )}

        <div className="account-deletion-section">
          <h2>Delete account</h2>

          {!confirmDeletion ? (
            <>
              <p className="secondary">
                Permanently delete your GoListGo account and all lists you own.
              </p>

              <div className="account-deletion-actions">
                <button
                  type="button"
                  className="account-delete-button"
                  disabled={busy || deleting}
                  onClick={() => {
                    setDeletionMessage('')
                    setConfirmDeletion(true)
                  }}
                >
                  Delete account
                </button>
              </div>
            </>
          ) : (
            <>
              <p>
                This will permanently delete your account
                ({email}) and cannot be undone.
              </p>

              <ul>
                <li>All lists you own and their contents will be deleted</li>
                <li>Other members will lose access to those lists</li>
                <li>You will be removed from lists owned by other people</li>
                <li>Your contributions to other people's lists will remain</li>
                <li>Your support enquiries and correspondence will be deleted</li>
              </ul>

              <div className="account-deletion-actions">
                <button
                  type="button"
                  className="secondary-button"
                  disabled={deleting}
                  onClick={() => {
                    setConfirmDeletion(false)
                    setDeletionMessage('')
                  }}
                >
                  Cancel
                </button>

                <button
                  type="button"
                  className="account-delete-button"
                  disabled={deleting || busy}
                  onClick={() => void permanentlyDeleteAccount()}
                >
                  {deleting ? 'Deleting account' : 'Permanently delete account'}
                </button>
              </div>
            </>
          )}

          {deletionMessage && (
            <Feedback message={deletionMessage} />
          )}
        </div>
      </section>
    </main>
  )
}