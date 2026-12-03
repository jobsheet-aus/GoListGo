import { browserClientInstanceId, supabase } from '../lib/supabase'
import type { OnlineItemSnapshot } from './types'

export function createList(id: string, name: string, kind: string, position: number) {
  const now = new Date().toISOString()
  return supabase.rpc('create_online_list', {
    target_list_id: id, target_name: name, target_kind: kind,
    target_position: position, target_created_at: now, target_updated_at: now,
  })
}

export function renameList(id: string, name: string) {
  return supabase.rpc('rename_online_list', {
    target_list_id: id, target_name: name, target_origin_client_id: browserClientInstanceId,
  })
}

export async function updateItems(items: OnlineItemSnapshot[], changes: Partial<Pick<OnlineItemSnapshot, 'description' | 'quantity' | 'completed'>>) {
  const ids = [...new Set(items.map(item => item.id))]

  if (!ids.length || !Object.keys(changes).length) {
    return { error: null }
  }

  const result = await supabase.from('items')
    .update({
      ...changes,
      updated_at: new Date().toISOString(),
      origin_client_id: browserClientInstanceId,
    }, { count: 'exact' })
    .in('id', ids)
    .is('deleted_at', null)

  if (result.error) return result

  if (result.count !== ids.length) {
    return { ...result, error: new Error('Could not confirm all item updates') }
  }

  return result
}

export function deleteItem(id: string) {
  return supabase.rpc('delete_online_item', {
    target_item_id: id, target_origin_client_id: browserClientInstanceId,
  })
}

export function deleteAllItems(id: string) {
  return supabase.rpc('delete_all_online_items', {
    target_list_id: id, target_origin_client_id: browserClientInstanceId,
  })
}

export function addItem(listId: string, description: string, quantity: number | null, position: number) {
  const now = new Date().toISOString()
  return supabase.from('items').insert({
    id: crypto.randomUUID(), list_id: listId, description, quantity, completed: false,
    position, created_at: now, updated_at: now, deleted_at: null,
    origin_client_id: browserClientInstanceId,
  })
}

export function leaveList(id: string) {
  return supabase.rpc('leave_online_list', {
    target_list_id: id,
  })
}
