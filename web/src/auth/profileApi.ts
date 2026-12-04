import { supabase } from '../lib/supabase'

export const DISPLAY_NAME_MAX_LENGTH = 50

export function requiresDisplayName(name: string | null): boolean {
  const trimmed = name?.trim() ?? ''

  return trimmed.length === 0 ||
    trimmed.length > DISPLAY_NAME_MAX_LENGTH ||
    trimmed.endsWith('@')
}

export async function loadDisplayName(
  accountId: string,
): Promise<string> {
  const { data, error } = await supabase
    .from('profiles')
    .select('display_name')
    .eq('user_id', accountId)
    .maybeSingle()

  if (error) throw error

  return data?.display_name ?? ''
}

export async function saveDisplayName(
  accountId: string,
  displayName: string,
): Promise<string> {
  const name = displayName.trim()

  if (requiresDisplayName(name)) {
    throw new Error('Invalid display name')
  }

  const { data, error } = await supabase
    .from('profiles')
    .upsert({
      user_id: accountId,
      display_name: name,
    }, {
      onConflict: 'user_id',
    })
    .select('display_name')
    .single()

  if (error) throw error

  return data.display_name
}