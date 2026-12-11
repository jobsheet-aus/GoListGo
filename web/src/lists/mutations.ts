import { browserClientInstanceId, supabase } from '../lib/supabase'
import type { OnlineItemSnapshot } from './types'
import {
  completionUndoFilter,
  type BulkCompletionItem,
} from './completionUndo'

export type { BulkCompletionItem } from './completionUndo'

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

export async function setItemsCompleted(
  items: OnlineItemSnapshot[],
  completed: boolean,
) {
  const ids = [...new Set(
    items.filter(item => item.completed !== completed).map(item => item.id),
  )]

  if (!ids.length) {
    return { error: null, data: [] as BulkCompletionItem[] }
  }

  return supabase.from('items')
    .update({
      completed,
      updated_at: new Date().toISOString(),
      origin_client_id: browserClientInstanceId,
    })
    .in('id', ids)
    .eq('completed', !completed)
    .is('deleted_at', null)
    .select('id,completion_revision')
}

export async function undoBulkCompletion(
  items: BulkCompletionItem[],
  completed: boolean,
) {
  if (!items.length) {
    return { error: null, restored: [] as string[] }
  }

  let filter: string

  try {
    filter = completionUndoFilter(items)
  } catch (error) {
    return {
      error: error instanceof Error
        ? error
        : new Error('Invalid completion undo'),
      restored: [] as string[],
    }
  }

  const result = await supabase.from('items')
    .update({
      completed: !completed,
      updated_at: new Date().toISOString(),
      origin_client_id: browserClientInstanceId,
    })
    .or(filter)
    .eq('completed', completed)
    .is('deleted_at', null)
    .select('id')

  return {
    error: result.error,
    restored: result.data?.map(item => item.id as string) ?? [],
  }
}

export function deleteItem(id: string) {
  return supabase.rpc('delete_online_item', {
    target_item_id: id, target_origin_client_id: browserClientInstanceId,
  })
}

export async function deleteSelectedItems(
  items: OnlineItemSnapshot[],
  isCurrentAccount: () => boolean,
) {
  const ids = [...new Set(
    items
      .filter(item => item.completed && item.deleted_at === null)
      .map(item => item.id),
  )]

  let confirmed = 0

  for (const id of ids) {
    if (!isCurrentAccount()) break

    try {
      const result = await deleteItem(id)

      if (!result.error) {
        confirmed += 1
      }
    } catch {
      // An uncertain request must not be reported as confirmed.
      // The caller refreshes the authoritative list snapshot.
    }
  }

  return {
    requested: ids.length,
    confirmed,
  }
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

export function getListOrderState(id: string) {
  return supabase.rpc('get_list_order_state', {
    target_list_id: id,
  })
}

export function applyItemOrder(
  listId: string,
  operationId: string,
  expectedRevision: number,
  orderedItemIds: string[],
  movedItemId: string,
) {
  return supabase.rpc('apply_online_reorder', {
    target_list_id: listId,
    target_operation_id: operationId,
    target_expected_revision: expectedRevision,
    target_order: orderedItemIds,
    target_moved_item_id: movedItemId,
    target_origin_client_id: browserClientInstanceId,
  })
}

export function reorderLists(
  expectedOrder: string[],
  desiredOrder: string[],
) {
  return supabase.rpc('reorder_my_online_lists', {
    expected_order: expectedOrder,
    desired_order: desiredOrder,
  })
}

export function deleteList(id: string) {
  return supabase.rpc('delete_online_list', {
    target_list_id: id,
    target_origin_client_id: browserClientInstanceId,
  })
}

export function leaveList(id: string) {
  return supabase.rpc('leave_online_list', {
    target_list_id: id,
  })
}
