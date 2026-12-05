import { formatInvitationDate } from './invitationDate'
import { Feedback } from '../components/Feedback'
import { listKindLabel } from '../lists/listKindLabel'
import { ActionMenu } from '../components/ActionMenu'
import { requiresDisplayName } from '../auth/profileApi'
import type { useInvitations } from './useInvitations'
import type { InvitationLink } from './invitationLink'
import type { InvitationAction, PendingInvitation } from './invitations'
import './PendingInvitations.css'

type PendingInvitationsProps = ReturnType<typeof useInvitations> & {
  invitationLink: InvitationLink | null
  dismissInvitationLink: () => void
  onDone: () => void
}

export function PendingInvitations({
  invitationLink, dismissInvitationLink, onDone, invitations, loading, loaded,
  loadError, actionError, busy, refresh, act,
}: PendingInvitationsProps) {
  const linkedId = invitationLink?.id
  const linkedInvitation = invitations.find(invitation => invitation.id.toLowerCase() === linkedId)
  const ordered = linkedInvitation
    ? [linkedInvitation, ...invitations.filter(invitation => invitation.id !== linkedInvitation.id)]
    : invitations

  async function respond(invitation: PendingInvitation, action: InvitationAction) {
    if (action === 'block' && !window.confirm('Block future invitations from this sender and decline their pending invitations?')) return
    if (await act(invitation.id, action)) {
      if (invitation.id.toLowerCase() === linkedId ||
          (action === 'block' && linkedInvitation?.invited_by === invitation.invited_by)) {
        dismissInvitationLink()
      }
    }
  }

  if (!invitationLink && !invitations.length && !loadError && !actionError && !busy) return null

  return (
    <main className="app-shell">
      <section className="auth-panel list-panel pending-invitations" aria-label="Invitations">
      <div className="list-header">
        <h1>Invitations{invitations.length > 0 ? ` (${invitations.length})` : ''}</h1>
        <div className="sharing-navigation">
          <button type="button" className="secondary-button compact-button" disabled={loading || busy}
            onClick={() => void refresh()}>
            {loading ? 'Refreshing' : 'Refresh'}
          </button>
          <button type="button" className="secondary-button compact-button" disabled={busy}
            onClick={onDone}>Done</button>
        </div>
      </div>
      {invitationLink && (!linkedId || (loaded && !loading && !linkedInvitation)) && (
        <div className="invitation-card">
          <p>This invitation is unavailable. It may have expired, been resolved, or belong to another email address.</p>
          <p className="secondary">To use another email address, sign out and sign in again.</p>
          <button type="button" className="secondary-button compact-button" onClick={dismissInvitationLink}>Dismiss</button>
        </div>
      )}
      {loadError && <Feedback message={loadError} />}
      {actionError && <Feedback message={actionError} />}
      {!loadError && invitations.length === 0 && (
        <p className="secondary">{loading ? 'Loading invitations' : 'No pending invitations'}</p>
      )}
      {ordered.map(invitation => (
        <article key={invitation.id} className="invitation-card">
          {invitation.id.toLowerCase() === linkedId && <p className="secondary">Invitation from your link</p>}
          <strong>{invitation.list_name}</strong>
          <p className="secondary">{listKindLabel(invitation.list_kind)}</p>
          <p>
            Invited by {requiresDisplayName(invitation.inviter_display_name)
              ? 'a GoListGo user'
              : invitation.inviter_display_name}
          </p>
          {invitation.inviter_email && invitation.inviter_email !== invitation.inviter_display_name && (
            <p className="secondary">{invitation.inviter_email}</p>
          )}
          {invitation.expires_at && (
            <p
              className="secondary"
              title={new Date(invitation.expires_at).toLocaleString('en-AU')}
            >
              Expires {formatInvitationDate(invitation.expires_at)}
            </p>
          )}
          <div className="invitation-actions">
            <button type="button" disabled={busy || loading || !loaded} onClick={() => void respond(invitation, 'accept')}>Accept</button>
            <button type="button" className="secondary-button" disabled={busy || loading || !loaded} onClick={() => void respond(invitation, 'decline')}>Decline</button>
            <ActionMenu
              label="Invitation actions"
              disabled={busy || loading || !loaded}
              actions={[
                {
                  label: 'Block sender',
                  destructive: true,
                  onSelect: () => void respond(invitation, 'block'),
                },
              ]}
            />
          </div>
        </article>
      ))}
      </section>
    </main>
  )
}
