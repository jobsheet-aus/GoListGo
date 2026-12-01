import { supabase } from '../lib/supabase'

export type PendingInvitation = {
  id: string
  list_id: string
  invited_by: string
  list_name: string
  list_kind: string
  inviter_display_name: string
  inviter_email: string | null
  expires_at: string
}

export type InvitationAction = 'accept' | 'decline' | 'block'

export async function getPendingInvitations(): Promise<PendingInvitation[]> {
  const { data, error } = await supabase.rpc('get_my_pending_invitations')
  if (error || !Array.isArray(data)) throw new Error('Could not load invitations')
  return data as PendingInvitation[]
}

export async function resolveInvitation(id: string, action: InvitationAction): Promise<void> {
  const rpc = {
    accept: 'accept_list_invitation',
    decline: 'decline_list_invitation',
    block: 'block_invitation_sender',
  }[action]
  const { error } = await supabase.rpc(rpc, { target_invitation_id: id })
  if (error) throw error
}

export type BlockedSender = {
  sender_id: string
  sender_email: string | null
  sender_display_name: string | null
  created_at: string
}

export async function getBlockedSenders(): Promise<BlockedSender[]> {
  const { data, error } = await supabase.rpc('get_my_invitation_blocks')

  if (error || !Array.isArray(data)) {
    throw new Error('Could not load blocked senders')
  }

  return data as BlockedSender[]
}

export async function unblockSender(senderId: string): Promise<void> {
  const { error } = await supabase.rpc('unblock_invitation_sender', {
    target_sender_id: senderId,
  })

  if (error) throw new Error('Could not unblock sender')
}
