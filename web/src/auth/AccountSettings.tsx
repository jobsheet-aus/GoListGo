import { useEffect, useRef, useState } from 'react'
import {
  DISPLAY_NAME_MAX_LENGTH,
  loadDisplayName,
  saveDisplayName,
} from './profileApi'

type Props = {
  accountId: string
  email: string
  getAccountGeneration: () => number
  isCurrentAccount: (account: string, generation: number) => boolean
  onDone: () => void
}

export function AccountSettings({
  accountId,
  email,
  getAccountGeneration,
  isCurrentAccount,
  onDone,
}: Props) {
  const [displayName, setDisplayName] = useState('')
  const [savedName, setSavedName] = useState('')
  const [loading, setLoading] = useState(true)
  const [loaded, setLoaded] = useState(false)
  const [busy, setBusy] = useState(false)
  const [message, setMessage] = useState('')
  const [loadAttempt, setLoadAttempt] = useState(0)
  const pending = useRef(false)
  const lifetime = useRef(0)

  useEffect(() => {
    const instance = ++lifetime.current
    const generation = getAccountGeneration()

    const current = () =>
      lifetime.current === instance &&
      isCurrentAccount(accountId, generation)

    void loadDisplayName(accountId, email).then(name => {
      if (!current()) return

      setDisplayName(name)
      setSavedName(name)
      setLoaded(true)
      setLoading(false)
    }).catch(() => {
      if (!current()) return

      setLoaded(false)
      setLoading(false)
      setMessage('Could not load account settings')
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
    trimmedName.length > 0 &&
    trimmedName.length <= DISPLAY_NAME_MAX_LENGTH &&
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
    setMessage('')

    try {
      const name = await saveDisplayName(accountId, trimmedName)

      if (current()) {
        setDisplayName(name)
        setSavedName(name)
        setMessage('Display name saved')
      }
    } catch {
      if (current()) {
        setMessage('Could not save display name')
      }
    } finally {
      pending.current = false

      if (current()) {
        setBusy(false)
      }
    }
  }

  function retry() {
    setLoading(true)
    setMessage('')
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
            disabled={busy}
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
              disabled={loading || !loaded || busy}
              onChange={event => {
                setDisplayName(event.target.value)
                setMessage('')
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
          <p className="message" role="status">{message}</p>
        )}
      </section>
    </main>
  )
}