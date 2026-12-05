import { feedback, type MessageSeverity } from '../feedback'
import { supabase } from '../lib/supabase'

export class SharingOperationError extends Error {
  readonly severity: MessageSeverity

  constructor(
    message: string,
    severity: MessageSeverity = 'error',
  ) {
    super(message)
    this.severity = severity
  }
}
export type Member = {
  user_id: string
  email: string | null
  display_name: string | null
}
export type OutgoingInvitation = {
  id: string
  invited_email: string
  expires_at: string
  email_attempted_at: string | null
  email_sent_at: string | null
}

export async function loadSharing(listId: string) {
  const [members, invitations] = await Promise.all([
    supabase.rpc('get_owner_list_member_emails', { target_list_id: listId }),
    supabase.from('list_invitations')
      .select('id,invited_email,expires_at,email_attempted_at,email_sent_at')
      .eq('list_id', listId).is('accepted_at', null).is('cancelled_at', null)
      .order('created_at'),
  ])
  if (members.error || invitations.error || !Array.isArray(members.data) || !Array.isArray(invitations.data)) {
    throw new SharingOperationError('Could not load sharing details')
  }
  const memberEmails = members.data as {
    user_id: string
    email: string | null
  }[]

  const profiles = new Map<string, string>()

  if (memberEmails.length) {
    const { data, error } = await supabase
      .from('profiles')
      .select('user_id,display_name')
      .in('user_id', memberEmails.map(member => member.user_id))

    if (error) {
      throw new SharingOperationError('Could not load member profiles')
    }

    for (const profile of data ?? []) {
      profiles.set(profile.user_id, profile.display_name)
    }
  }

  return {
    members: memberEmails.map(member => ({
      ...member,
      display_name: profiles.get(member.user_id) ?? null,
    })),
    invitations: invitations.data as OutgoingInvitation[],
  }
}

export async function sendInvitation(listId: string, email: string, resendInvitationId?: string) {
  const { data, error } = await supabase.functions.invoke('invite-list', {
    body: { listId, email, ...(resendInvitationId ? { resendInvitationId } : {}) },
  })
  if (error) {
    // Use only known server error codes, never arbitrary response text.
    const context = (error as { context?: unknown }).context
    if (context instanceof Response) {
      const result = await context.json().catch(() => null)
      switch (result?.code) {
        case 'ALREADY_MEMBER': throw new SharingOperationError('This person is already a member', 'warning')
        case 'INVITATION_PENDING': throw new SharingOperationError('An invitation is already pending', 'warning')
        case 'RATE_LIMITED': throw new SharingOperationError('Invitation sending limit reached; try again later', 'warning')
        case 'INVITATION_INACTIVE': throw new SharingOperationError('Invitation is no longer active', 'warning')
        case 'INVALID_REQUEST': throw new SharingOperationError('Check the recipient email address', 'warning')
        case 'INVITATION_UNAVAILABLE': throw new SharingOperationError('Invitation cannot be sent')
      }
    }
    throw new SharingOperationError('Could not confirm invitation outcome')
  }
  if (typeof data?.invitationId !== 'string' || typeof data.emailAccepted !== 'boolean') {
    throw new SharingOperationError('Could not confirm invitation outcome')
  }
  return data.emailAccepted
    ? feedback('Email accepted by delivery provider', 'success')
    : feedback('Invitation saved, but email submission is unconfirmed', 'warning')
}

export async function cancelInvitation(listId: string, id: string) {
  const { error } = await supabase.rpc('cancel_list_invitation', {
    target_list_id: listId, target_invitation_id: id,
  })
  if (error) throw new SharingOperationError('Could not cancel invitation')
  return feedback('Invitation cancelled', 'success')
}

export async function removeMember(listId: string, id: string) {
  const { error } = await supabase.rpc('remove_list_member', {
    target_list_id: listId, target_user_id: id,
  })
  if (error) throw new SharingOperationError('Could not remove member')
  return feedback('Member removed', 'success')
}
