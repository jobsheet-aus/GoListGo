export type ListNotificationLink = {
  id: string | null
}

export function readListNotificationLink(
  pathname: string,
  search: string,
): ListNotificationLink | null {
  if (pathname.replace(/\/+$/, '') !== '/list') {
    return null
  }

  const ids = new URLSearchParams(search).getAll('id')

  if (ids.length !== 1) {
    return { id: null }
  }

  const id = ids[0]

  const valid =
    /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i.test(id)

  return {
    id: valid ? id.toLowerCase() : null,
  }
}
