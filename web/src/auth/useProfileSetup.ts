import { useCallback, useEffect, useState } from 'react'
import { loadDisplayName, requiresDisplayName } from './profileApi'

type ProfileStatus = 'loading' | 'required' | 'ready' | 'error'

type ProfileState = {
  accountId: string
  accountEpoch: number
  status: ProfileStatus
}

export function useProfileSetup(
  accountId: string | null,
  accountEpoch: number,
  getAccountGeneration: () => number,
  isCurrentAccount: (account: string, generation: number) => boolean,
) {
  const [state, setState] = useState<ProfileState | null>(null)
  const [attempt, setAttempt] = useState(0)

  useEffect(() => {
    if (!accountId) return

    let active = true
    const generation = getAccountGeneration()

    const current = () =>
      active && isCurrentAccount(accountId, generation)

    void loadDisplayName(accountId).then(name => {
      if (!current()) return

      setState({
        accountId,
        accountEpoch,
        status: requiresDisplayName(name) ? 'required' : 'ready',
      })
    }).catch(() => {
      if (!current()) return

      setState({
        accountId,
        accountEpoch,
        status: 'error',
      })
    })

    return () => {
      active = false
    }
  }, [
    accountId,
    accountEpoch,
    attempt,
    getAccountGeneration,
    isCurrentAccount,
  ])

  const status: ProfileStatus =
    state &&
    state.accountId === accountId &&
    state.accountEpoch === accountEpoch
      ? state.status
      : 'loading'

  const retry = useCallback(() => {
    setState(null)
    setAttempt(previous => previous + 1)
  }, [])

  function complete() {
    if (!accountId) return

    setState({
      accountId,
      accountEpoch,
      status: 'ready',
    })
  }

  return { status, retry, complete }
}