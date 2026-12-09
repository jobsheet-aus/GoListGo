export type BulkCompletionItem = {
  id: string
  completion_revision: number
}

export function completionUndoFilter(
  items: BulkCompletionItem[],
): string {
  const revisions = new Map<string, number>()

  for (const item of items) {
    if (
      !/^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i.test(item.id)
    ) {
      throw new Error('Invalid completion undo item identity')
    }

    if (
      !Number.isSafeInteger(item.completion_revision) ||
      item.completion_revision < 0
    ) {
      throw new Error('Invalid completion revision')
    }

    const existing = revisions.get(item.id)

    if (
      existing !== undefined &&
      existing !== item.completion_revision
    ) {
      throw new Error('Conflicting completion revisions')
    }

    revisions.set(item.id, item.completion_revision)
  }

  return [...revisions.entries()]
    .map(([id, revision]) =>
      `and(id.eq.${id},completion_revision.eq.${revision})`,
    )
    .join(',')
}
