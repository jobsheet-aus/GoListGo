import { supabase } from '../lib/supabase'

export type ListNotificationResult = {
  status: 'queued' | 'already_queued' | 'no_recipients'
  recipient_count: number
}

export async function notifyListMembers(
  accountId: string,
  listId: string,
  requestId: string,
): Promise<ListNotificationResult> {
  const { data, error } = await supabase.rpc('notify_list_members', {
    target_account_id: accountId,
    target_list_id: listId,
    target_request_id: requestId,
  })

  if (error) {
    switch (error.message) {
      case 'Please wait before notifying this list again':
      case 'Daily notification limit reached':
      case 'Verified email address required':
      case 'List not found or access denied':
        throw new Error(error.message)
      default:
        throw new Error('Could not confirm notification request. Retry to check')
    }
  }

  if (
    !data ||
    !['queued', 'already_queued', 'no_recipients'].includes(data.status) ||
    !Number.isSafeInteger(data.recipient_count) ||
    data.recipient_count < 0 ||
    (data.status === 'no_recipients') !== (data.recipient_count === 0)
  ) {
    throw new Error('Could not confirm notification request. Retry to check')
  }

  return data as ListNotificationResult
}

export async function processNotificationDelivery(): Promise<void> {
  const { error } = await supabase.functions.invoke('send-push-outbox', {
    body: {},
  })

  if (error) throw error
}
