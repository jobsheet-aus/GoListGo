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

// Retain the existing upsert contract until database write semantics are reviewed.
export function updateItems(items: OnlineItemSnapshot[], changes: Partial<Pick<OnlineItemSnapshot, 'description' | 'quantity' | 'completed'>>) {
  const updatedAt = new Date().toISOString()
  return supabase.from('items').upsert(items.map(item => ({
    id: item.id, list_id: item.list_id, description: item.description, quantity: item.quantity,
    completed: item.completed, position: item.position, created_at: item.created_at,
    deleted_at: item.deleted_at, ...changes, updated_at: updatedAt, origin_client_id: browserClientInstanceId,
  })))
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
