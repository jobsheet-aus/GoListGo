import { useCallback, useEffect, useRef, useState } from 'react'
import { cancelInvitation, loadSharing, removeMember, sendInvitation } from './ownerSharingApi'
import type { Member, OutgoingInvitation } from './ownerSharingApi'
import './OwnerSharing.css'

type Props = {
  accountId: string
  listId: string
  listName: string
  getAccountGeneration: () => number
  isCurrentAccount: (account: string, generation: number) => boolean
  onDone: () => void
}

export function OwnerSharing({ accountId, listId, listName, getAccountGeneration, isCurrentAccount, onDone }: Props) {
  const [members, setMembers] = useState<Member[]>([])
  const [invitations, setInvitations] = useState<OutgoingInvitation[]>([])
  const [email, setEmail] = useState('')
  const [loading, setLoading] = useState(true)
  const [loaded, setLoaded] = useState(false)
  const [busy, setBusy] = useState(false)
  const [message, setMessage] = useState('')
  const [loadError, setLoadError] = useState('')
  const life = useRef(0)
  const active = useRef(false)
  const request = useRef(0)
  const pending = useRef(false)

  const [currentTime, setCurrentTime] = useState(() => Date.now())

  useEffect(() => {
    const timer = window.setInterval(() => {
      setCurrentTime(Date.now())
    }, 1000)

    return () => window.clearInterval(timer)
  }, [])

  const refresh = useCallback(async () => {
    const generation = getAccountGeneration()
    const lifecycle = life.current
    const ticket = ++request.current
    const current = () => active.current && life.current === lifecycle &&
      request.current === ticket && isCurrentAccount(accountId, generation)
    if (!current()) return
    setLoading(true)
    setLoadError('')
    try {
      const result = await loadSharing(listId)
      if (!current()) return
      setMembers(result.members)
      setInvitations(result.invitations)
      setLoaded(true)
    } catch {
      if (current()) {
        setLoaded(false)
        setLoadError('Could not load sharing details')
      }
    } finally {
      if (current()) setLoading(false)
    }
  }, [accountId, listId, getAccountGeneration, isCurrentAccount])

  useEffect(() => {
    active.current = true
    const reconcile = () => { if (!pending.current) void refresh() }
    const onVisibility = () => { if (document.visibilityState === 'visible') reconcile() }
    reconcile()
    window.addEventListener('online', reconcile)
    document.addEventListener('visibilitychange', onVisibility)
    return () => {
      active.current = false
      life.current += 1
      request.current += 1
      pending.current = false
      window.removeEventListener('online', reconcile)
      document.removeEventListener('visibilitychange', onVisibility)
    }
  }, [refresh])

  async function act(operation: () => Promise<string>, failure: string, clearEmail = false) {
    const generation = getAccountGeneration()
    const lifecycle = life.current
    const current = () => active.current && life.current === lifecycle && isCurrentAccount(accountId, generation)
    if (!current() || pending.current || !loaded) return
    pending.current = true
    request.current += 1
    setBusy(true)
    setMessage('')
    try {
      const result = await operation()
      if (current()) {
        setMessage(result)
        if (clearEmail) setEmail('')
      }
    } catch (error) {
      if (current()) setMessage(error instanceof Error && error.name === 'Error' &&
        // Only messages from our own operation wrappers are intended for display.
        safeMessages.has(error.message) ? error.message : failure)
    } finally {
      if (current()) {
        await refresh()
        if (current()) {
          pending.current = false
          setBusy(false)
        }
      }
    }
  }

  const disabled = busy || loading || !loaded
  const orderedMembers = [...members].sort((a, b) =>
    Number(b.user_id === accountId) - Number(a.user_id === accountId) ||
    (a.email ?? '').localeCompare(b.email ?? ''))

  return (
    <main className="app-shell">
      <section className="auth-panel list-panel owner-sharing">
        <div className="list-header">
          <div><h1>Sharing</h1><p className="secondary">{listName}</p></div>
          <button type="button" className="secondary-button compact-button" onClick={onDone}>Done</button>
        </div>
        <form className="sharing-invite-form" onSubmit={event => {
          event.preventDefault()
          if (email.trim()) void act(() => sendInvitation(listId, email.trim()), 'Could not confirm invitation outcome', true)
        }}>
          <label htmlFor="sharing-email">Invite someone</label>
          <input id="sharing-email" type="email" autoComplete="email" placeholder="Email address"
            maxLength={254} required disabled={disabled} value={email} onChange={event => setEmail(event.target.value)} />
          <button type="submit" disabled={disabled || !email.trim()}>Invite</button>
        </form>
        {message && <p className="message" role="status">{message}</p>}
        {loadError && <p className="message" role="status">{loadError}</p>}
        <div className="online-lists-heading">
          <h2>Members</h2>
          <button type="button" className="secondary-button compact-button" disabled={busy || loading}
            onClick={() => void refresh()}>{loading ? 'Refreshing' : 'Refresh'}</button>
        </div>
        {loaded && orderedMembers.map(member => (
          <div className="sharing-row" key={member.user_id}>
            <div>{member.user_id === accountId ? <strong>You (owner)</strong> : member.email || 'Member'}
              {member.user_id === accountId && member.email && <p className="secondary">{member.email}</p>}</div>
            {member.user_id !== accountId && <button type="button" className="secondary-button compact-button" disabled={disabled}
              onClick={() => {
                if (window.confirm(`Remove ${member.email || 'this member'} from this list?`)) {
                  void act(() => removeMember(listId, member.user_id), 'Could not remove member')
                }
              }}>Remove</button>}
          </div>
        ))}
        <h2>Pending invitations</h2>
        {loaded && !invitations.length && <p className="secondary">No pending invitations</p>}
        {loaded && invitations.map(invitation => {
          const expired = Date.parse(invitation.expires_at) <= currentTime
          const recorded = invitation.email_sent_at && (!invitation.email_attempted_at ||
            Date.parse(invitation.email_sent_at) >= Date.parse(invitation.email_attempted_at))
          return <div className="sharing-invitation" key={invitation.id}>
            <strong>{invitation.invited_email}</strong>
            <p className="secondary">{expired ? 'Expired' : recorded ? 'Awaiting acceptance' : 'Email submission unconfirmed'}</p>
            <p className="secondary">Expires {new Date(invitation.expires_at).toLocaleString('en-AU')}</p>
            <div className="sharing-navigation">
              {!expired && <button type="button" className="secondary-button compact-button" disabled={disabled}
                onClick={() => void act(() => sendInvitation(listId, invitation.invited_email, invitation.id), 'Could not confirm invitation outcome')}>Resend</button>}
              <button type="button" className="secondary-button compact-button" disabled={disabled}
                onClick={() => {
                  if (window.confirm(`Cancel the invitation to ${invitation.invited_email}?`)) {
                    void act(() => cancelInvitation(listId, invitation.id), 'Could not cancel invitation')
                  }
                }}>Cancel</button>
            </div>
          </div>
        })}
      </section>
    </main>
  )
}

const safeMessages = new Set([
  'This person is already a member', 'An invitation is already pending',
  'Invitation sending limit reached; try again later', 'Invitation is no longer active',
  'Check the recipient email address', 'Invitation cannot be sent',
  'Could not confirm invitation outcome', 'Could not cancel invitation', 'Could not remove member',
])
