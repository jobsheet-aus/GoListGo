// Request identities are valid only within the originating account session.
export function isCurrentRequest(
  account: string, generation: number, request: number,
  currentAccount: string | null, currentGeneration: number, currentRequest: number,
): boolean {
  return account === currentAccount && generation === currentGeneration && request === currentRequest
}

export function isWithdrawnSnapshot(state: string): boolean {
  return state === 'removed' || state === 'deleted' || state === 'not_found'
}
