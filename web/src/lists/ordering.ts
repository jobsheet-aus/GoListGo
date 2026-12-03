export type OrderEntry = {
  id: string
  completed?: boolean
}

export function moveEntry<T extends OrderEntry>(
  entries: readonly T[],
  movedId: string,
  targetId: string,
): T[] {
  const result = [...entries]

  const from = result.findIndex(entry => entry.id === movedId)
  const to = result.findIndex(entry => entry.id === targetId)

  if (from < 0 || to < 0 || from === to) {
    return result
  }

  if (result[from].completed !== result[to].completed) {
    return result
  }

  const [moved] = result.splice(from, 1)
  result.splice(to, 0, moved)

  return result
}

export function sameOrder(
  left: readonly OrderEntry[],
  right: readonly OrderEntry[],
): boolean {
  return left.length === right.length &&
    left.every((entry, index) =>
      entry.id === right[index].id &&
      entry.completed === right[index].completed,
    )
}