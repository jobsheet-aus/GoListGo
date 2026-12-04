import { supabase } from '../lib/supabase'

export type SupportUnreadCounts = {
  personal: number
  staff: number
}

export async function getSupportUnreadCounts(): Promise<SupportUnreadCounts> {
  const { data, error } = await supabase.rpc('get_support_unread_counts')

  if (error) throw error

  if (
    !Number.isSafeInteger(data?.personal) ||
    !Number.isSafeInteger(data?.staff) ||
    data.personal < 0 ||
    data.staff < 0
  ) {
    throw new Error('Invalid support unread counts')
  }

  return data
}

export type SupportAccess = {
  is_staff: boolean
  restricted: boolean
}

export type SupportThread = {
  id: string
  subject: string
  created_at: string
  updated_at: string
  closed_at: string | null
  latest_message: string | null
  latest_from_support: boolean | null
  unread: boolean
  owner_id?: string
  owner_email?: string
  owner_display_name?: string | null
  owner_restricted?: boolean
}

export type SupportMessage = {
  id: string
  body: string
  from_support: boolean
  created_at: string
}

export async function getSupportAccess(): Promise<SupportAccess> {
  const { data, error } = await supabase.rpc('get_support_access')

  if (error) throw error

  if (
    typeof data?.is_staff !== 'boolean' ||
    typeof data?.restricted !== 'boolean'
  ) {
    throw new Error('Invalid support access response')
  }

  return data
}

export async function getSupportThreads(
  staffView: boolean,
): Promise<SupportThread[]> {
  const { data, error } = await supabase.rpc('get_support_threads', {
    p_staff_view: staffView,
  })

  if (error) throw error
  if (!Array.isArray(data)) throw new Error('Invalid support inbox response')

  return data
}

export async function getSupportMessages(
  threadId: string,
  staffView: boolean,
): Promise<SupportMessage[]> {
  const { data, error } = await supabase.rpc('get_support_messages', {
    p_thread_id: threadId,
    p_staff_view: staffView,
  })

  if (error) throw error
  if (!Array.isArray(data)) throw new Error('Invalid correspondence response')

  return data
}

export async function createSupportThread(
  subject: string,
  message: string,
  requestId: string,
): Promise<string> {
  const { data, error } = await supabase.rpc('create_support_thread', {
    p_subject: subject,
    p_message: message,
    p_request_id: requestId,
  })

  if (error) throw error
  if (typeof data !== 'string') throw new Error('Unconfirmed enquiry creation')

  return data
}

export async function sendSupportMessage(
  threadId: string,
  message: string,
  asSupport: boolean,
  requestId: string,
): Promise<string> {
  const { data, error } = await supabase.rpc('send_support_message', {
    p_thread_id: threadId,
    p_message: message,
    p_as_support: asSupport,
    p_request_id: requestId,
  })

  if (error) throw error
  if (typeof data !== 'string') throw new Error('Unconfirmed message submission')

  return data
}

export async function setSupportThreadClosed(
  threadId: string,
  closed: boolean,
): Promise<void> {
  const { error } = await supabase.rpc('set_support_thread_closed', {
    p_thread_id: threadId,
    p_closed: closed,
  })

  if (error) throw error
}

export async function setSupportRestriction(
  accountId: string,
  restricted: boolean,
): Promise<void> {
  const { error } = await supabase.rpc('set_support_restriction', {
    p_user_id: accountId,
    p_restricted: restricted,
  })

  if (error) throw error
}