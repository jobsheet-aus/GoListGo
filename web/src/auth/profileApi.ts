import { supabase } from '../lib/supabase'

export const DISPLAY_NAME_MAX_LENGTH = 50

export function defaultDisplayName(email: string): string {
  const localPart = email.split('@')[0].trim() || 'user'
  return `${localPart.slice(0, DISPLAY_NAME_MAX_LENGTH - 1)}@`
}

export async function loadDisplayName(
  accountId: string,
  email: string,
): Promise<string> {
  const { data, error } = await supabase
    .from('profiles')
    .select('display_name')
    .eq('user_id', accountId)
    .maybeSingle()

  if (error) throw error

  return data?.display_name ?? defaultDisplayName(email)
}

export async function saveDisplayName(
  accountId: string,
  displayName: string,
): Promise<string> {
  const name = displayName.trim()

  if (!name || name.length > DISPLAY_NAME_MAX_LENGTH) {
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