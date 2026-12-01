export function listKindLabel(kind: string) {
  return kind === 'TODO' ? 'To-do' : kind === 'SHOPPING' ? 'Shopping' : 'Discussion points'
}
