import { formatInvitationDate } from './invitationDate'
import { Feedback } from '../components/Feedback'
import { feedback, type FeedbackMessage } from '../feedback'
import { useCallback, useEffect, useState } from 'react'
import { createReconciliationGate } from './reconciliationGate'
import { cancelInvitation, loadSharing, removeMember, sendInvitation, SharingOperationError } from './ownerSharingApi'
import type { Member, OutgoingInvitation } from './ownerSharingApi'
import { requiresDisplayName } from '../auth/profileApi'
import './OwnerSharing.css'

type Props = {
  accountId: string
  listId: string
  listName: string
  getAccountGeneration: () => number
  isCurrentAccount: (account: string, generation: number) => boolean
  accountRevision: number
  onDone: () => void
}

export function OwnerSharing({ accountId, listId, listName, getAccountGeneration, isCurrentAccount, accountRevision, onDone }: Props) {
  const [members, setMembers] = useState<Member[]>([])
  const [invitations, setInvitations] = useState<OutgoingInvitation[]>([])
  const [email, setEmail] = useState('')
  const [loading, setLoading] = useState(true)
  const [loaded, setLoaded] = useState(false)
  const [busy, setBusy] = useState(false)
  const [message, setMessage] = useState<FeedbackMessage | null>(null)
  const [loadError, setLoadError] = useState('')
  const [gate] = useState(createReconciliationGate)

  const [currentTime, setCurrentTime] = useState(() => Date.now())

  useEffect(() => {
    const timer = window.setInterval(() => {
      setCurrentTime(Date.now())
    }, 60000)

    return () => window.clearInterval(timer)
  }, [])

  const refresh = useCallback(async (action?: number) => {
    const generation = getAccountGeneration()
    if (!isCurrentAccount(accountId, generation)) return
    const ticket = gate.beginRead(action)
    if (ticket === null) return
    const current = () => gate.isReadCurrent(ticket) && isCurrentAccount(accountId, generation)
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
  }, [accountId, listId, gate, getAccountGeneration, isCurrentAccount])

  useEffect(() => {
    gate.activate()
    return gate.reset
  }, [gate, refresh])

  useEffect(() => {
    const timer = window.setTimeout(() => {
      void refresh()
    }, 0)

    return () => window.clearTimeout(timer)
  }, [refresh, accountRevision])

  async function act(operation: () => Promise<FeedbackMessage>, failure: string, clearEmail = false) {
    const generation = getAccountGeneration()
    if (!isCurrentAccount(accountId, generation) || loading || !loaded) return
    const ticket = gate.beginWrite()
    if (ticket === null) return
    const current = () => gate.isWriteCurrent(ticket) && isCurrentAccount(accountId, generation)
    setBusy(true)
    setMessage(null)
    try {
      const result = await operation()
      if (current()) {
        setMessage(result)
        if (clearEmail) setEmail('')
      }
    } catch (error) {
      if (current()) setMessage(error instanceof SharingOperationError
        ? feedback(error.message, error.severity)
        : feedback(failure, 'error'))
    } finally {
      if (current()) {
        await gate.reconcileAfterWrite(ticket, current, refresh)
      }
      const stillCurrent = current()
      if (gate.release(ticket) && stillCurrent) setBusy(false)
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
          <button type="button" className="secondary-button compact-button" disabled={busy} onClick={onDone}>Done</button>
        </div>
        <form className="sharing-invite-form" onSubmit={event => {
          event.preventDefault()
          if (email.trim()) void act(() => sendInvitation(listId, email.trim()), 'Could not confirm invitation outcome', true)
        }}>
          <label htmlFor="sharing-email">Invite someone</label>
          <div className="sharing-invite-controls">
            <input id="sharing-email" type="email" autoComplete="email" placeholder="Email address"
              maxLength={254} required disabled={disabled} value={email} onChange={event => setEmail(event.target.value)} />
            <button type="submit" disabled={disabled || !email.trim()}>Invite</button>
          </div>
        </form>
        {message && <Feedback message={message} />}
        {loadError && <Feedback message={loadError} />}
        <div className="online-lists-heading">
          <h2>Members</h2>
          <button type="button" className="secondary-button compact-button" disabled={busy || loading}
            onClick={() => void refresh()}>{loading ? 'Refreshing' : 'Refresh'}</button>
        </div>
        {loaded && orderedMembers.map(member => (
          <div className="sharing-row" key={member.user_id}>
            <div>
              <strong>
                {member.user_id === accountId
                  ? 'You (owner)'
                  : requiresDisplayName(member.display_name)
                    ? 'Member'
                    : member.display_name}
              </strong>
              {member.email && (
                <p className="secondary">{member.email}</p>
              )}
            </div>
            {member.user_id !== accountId && <button type="button" className="secondary-button compact-button" disabled={disabled}
              onClick={() => {
                if (window.confirm(`Remove ${member.email || 'this member'} from this list?`)) {
                  void act(() => removeMember(listId, member.user_id), 'Could not remove member')
                }
              }}>Remove</button>}
          </div>
        ))}
        <div className="sharing-section-heading">
          <h2>Pending invitations</h2>
        </div>
        {loaded && !invitations.length && <p className="secondary">No pending invitations</p>}
        {loaded && invitations.map(invitation => {
          const expired = Date.parse(invitation.expires_at) <= currentTime
          const recorded = invitation.email_sent_at && (!invitation.email_attempted_at ||
            Date.parse(invitation.email_sent_at) >= Date.parse(invitation.email_attempted_at))
          return <div className="sharing-invitation" key={invitation.id}>
            <strong>{invitation.invited_email}</strong>
            <p className="secondary">{expired ? 'Expired' : recorded ? 'Awaiting acceptance' : 'Email submission unconfirmed'}</p>
            <p className="secondary">Expires {formatInvitationDate(invitation.expires_at)}</p>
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
