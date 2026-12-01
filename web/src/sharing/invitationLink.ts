export type InvitationLink = { id: string | null }

const uuidPattern = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i

// A link is a display hint only. It never grants authority or supplies an email.
export function readInvitationLink(pathname: string, search: string): InvitationLink | null {
  if (pathname.replace(/\/+$/, '') !== '/invite') return null
  const ids = new URLSearchParams(search).getAll('id')
  return { id: ids.length === 1 && uuidPattern.test(ids[0]) ? ids[0].toLowerCase() : null }
}
