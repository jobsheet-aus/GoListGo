import { Feedback } from '../components/Feedback'
import { useRef, useState } from 'react'
import {
  DISPLAY_NAME_MAX_LENGTH,
  requiresDisplayName,
  saveDisplayName,
} from './profileApi'

type Props = {
  accountId: string
  email: string
  getAccountGeneration: () => number
  isCurrentAccount: (account: string, generation: number) => boolean
  onComplete: () => void
  signOut: () => Promise<void>
  authBusy: boolean
}

export function ProfileSetup({
  accountId,
  email,
  getAccountGeneration,
  isCurrentAccount,
  onComplete,
  signOut,
  authBusy,
}: Props) {
  const [name, setName] = useState('')
  const [saving, setSaving] = useState(false)
  const [message, setMessage] = useState('')
  const pending = useRef(false)

  const disabled = saving || authBusy
  const valid = !requiresDisplayName(name)

  async function save() {
    if (!valid || disabled || pending.current) return

    const generation = getAccountGeneration()

    if (!isCurrentAccount(accountId, generation)) return

    pending.current = true
    setSaving(true)
    setMessage('')

    try {
      await saveDisplayName(accountId, name)

      if (isCurrentAccount(accountId, generation)) {
        onComplete()
      }
    } catch {
      if (isCurrentAccount(accountId, generation)) {
        setMessage('Could not save your display name. Please try again')
      }
    } finally {
      pending.current = false

      if (isCurrentAccount(accountId, generation)) {
        setSaving(false)
      }
    }
  }

  return (
    <main className="app-shell">
      <section className="auth-panel profile-setup">
        <h1>GoListGo</h1>

        <h2>Choose your display name</h2>

        <p className="secondary">
          This is how other people will identify you when sharing lists.
        </p>

        <p className="secondary profile-setup-email">{email}</p>

        <form onSubmit={event => {
          event.preventDefault()
          void save()
        }}>
          <label htmlFor="setup-display-name">Display name</label>

          <input
            id="setup-display-name"
            type="text"
            autoComplete="nickname"
            placeholder="Enter your name"
            maxLength={DISPLAY_NAME_MAX_LENGTH}
            value={name}
            disabled={disabled}
            onChange={event => {
              setName(event.target.value)
              setMessage('')
            }}
          />

          <button type="submit" disabled={disabled || !valid}>
            {saving ? 'Saving' : 'Continue'}
          </button>
        </form>

        <button
          type="button"
          className="secondary-button"
          disabled={disabled}
          onClick={() => void signOut()}
        >
          Sign out
        </button>

        {message && (
          <Feedback message={message} />
        )}
      </section>
    </main>
  )
}