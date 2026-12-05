import { Feedback } from '../components/Feedback'
import { feedback, type FeedbackMessage } from '../feedback'
import { useCallback, useEffect, useState } from 'react'
import { createReconciliationGate } from './reconciliationGate'
import { getBlockedSenders, unblockSender } from './invitations'
import type { BlockedSender } from './invitations'
import './OwnerSharing.css'

type Props = {
  accountId: string
  accountRevision: number
  getAccountGeneration: () => number
  isCurrentAccount: (account: string, generation: number) => boolean
  onDone: () => void
}

export function BlockedSenders({
  accountId,
  accountRevision,
  getAccountGeneration,
  isCurrentAccount,
  onDone,
}: Props) {
  const [senders, setSenders] = useState<BlockedSender[]>([])
  const [loading, setLoading] = useState(true)
  const [loaded, setLoaded] = useState(false)
  const [busy, setBusy] = useState(false)
  const [loadError, setLoadError] = useState('')
  const [message, setMessage] = useState<FeedbackMessage | null>(null)
  const [gate] = useState(createReconciliationGate)

  const refresh = useCallback(async (action?: number) => {
    const generation = getAccountGeneration()

    if (!isCurrentAccount(accountId, generation)) return

    const ticket = gate.beginRead(action)
    if (ticket === null) return

    const current = () =>
      gate.isReadCurrent(ticket) &&
      isCurrentAccount(accountId, generation)

    setLoading(true)
    setLoadError('')

    try {
      const result = await getBlockedSenders()

      if (current()) {
        setSenders(result)
        setLoaded(true)
      }
    } catch {
      if (current()) {
        setLoaded(false)
        setLoadError('Could not load blocked senders')
      }
    } finally {
      if (current()) setLoading(false)
    }
  }, [accountId, gate, getAccountGeneration, isCurrentAccount])

  useEffect(() => {
    gate.activate()
    return gate.reset
  }, [gate, refresh])

  useEffect(() => {
    const timer = window.setTimeout(() => {
      void refresh()
    }, 0)

    return () => window.clearTimeout(timer)
  }, [refresh, accountRevision])

  async function unblock(sender: BlockedSender) {
    const generation = getAccountGeneration()

    if (loading || !loaded ||
        !isCurrentAccount(accountId, generation)) return

    const ticket = gate.beginWrite()
    if (ticket === null) return

    const current = () =>
      gate.isWriteCurrent(ticket) &&
      isCurrentAccount(accountId, generation)

    setBusy(true)
    setMessage(null)

    try {
      await unblockSender(sender.sender_id)

      if (current()) {
        setSenders(previous => previous.filter(
          entry => entry.sender_id !== sender.sender_id
        ))
        setMessage(feedback('Sender unblocked', 'success'))
      }
    } catch {
      if (current()) {
        setMessage(feedback('Could not confirm unblock outcome', 'error'))
      }
    } finally {
      try {
        if (current()) {
          await gate.reconcileAfterWrite(ticket, current, refresh)
        }
      } finally {
        const stillCurrent = current()

        if (gate.release(ticket) && stillCurrent) {
          setBusy(false)
        }
      }
    }
  }

  const disabled = busy || loading || !loaded

  return (
    <main className="app-shell">
      <section className="auth-panel list-panel owner-sharing">
        <div className="list-header">
          <div>
            <h1>Blocked senders</h1>
          </div>

          <button
            type="button"
            className="secondary-button compact-button"
            disabled={busy}
            onClick={onDone}
          >
            Done
          </button>
        </div>

        <p className="secondary">
          Blocked senders cannot invite you to share lists.
          Unblocking allows future invitations.
        </p>

        <div className="online-lists-heading">
          <h2>Senders</h2>

          <button
            type="button"
            className="secondary-button compact-button"
            disabled={busy || loading}
            onClick={() => void refresh()}
          >
            {loading ? 'Refreshing' : 'Refresh'}
          </button>
        </div>

        {loaded && senders.length === 0 && (
          <p className="secondary">No blocked senders</p>
        )}

        {loaded && senders.map(sender => (
          <div className="sharing-row" key={sender.sender_id}>
            <div>
              <strong>
                {sender.sender_display_name ||
                  sender.sender_email ||
                  'Unknown sender'}
              </strong>

              {sender.sender_email &&
                sender.sender_email !== sender.sender_display_name &&
                sender.sender_display_name && (
                  <p className="secondary">{sender.sender_email}</p>
                )}
            </div>

            <button
              type="button"
              className="secondary-button compact-button"
              disabled={disabled}
              onClick={() => void unblock(sender)}
            >
              Unblock
            </button>
          </div>
        ))}

        {loadError && (
          <Feedback message={loadError} />
        )}

        {message && (
          <Feedback message={message} />
        )}
      </section>
    </main>
  )
}