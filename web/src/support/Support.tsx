import { Feedback } from '../components/Feedback'
import { feedback, type FeedbackMessage } from '../feedback'
import { useCallback, useEffect, useRef, useState } from 'react'
import {
  getSupportAccess,
  getSupportThreads,
  getSupportMessages,
  createSupportThread,
  sendSupportMessage,
  setSupportThreadClosed,
  setSupportRestriction,
} from './supportApi'
import type {
  SupportAccess,
  SupportThread,
  SupportMessage,
  SupportUnreadCounts,
} from './supportApi'
import './Support.css'

type Props = {
  accountId: string
  getAccountGeneration: () => number
  isCurrentAccount: (account: string, generation: number) => boolean
  unreadCounts: SupportUnreadCounts
  refreshCycle: number
  onUnreadChanged: () => Promise<void>
  onDone: () => void
}

const dateFormatter = new Intl.DateTimeFormat('en-AU', {
  dateStyle: 'medium',
  timeStyle: 'short',
})

const knownErrors = new Set([
  'Verified email address required',
  'Support administration access required',
  'Support submissions are restricted',
  'Daily new enquiry limit reached',
  'Daily support message limit reached',
  'This enquiry is closed',
  'Enquiry not found or access denied',
  'Enquiry not found',
  'Support administrators cannot be restricted',
  'Subject must contain 1 to 100 characters',
  'Message must contain 1 to 3000 characters',
])

function describeError(error: unknown, fallback: string): string {
  if (
    typeof error === 'object' &&
    error !== null &&
    'message' in error &&
    typeof error.message === 'string' &&
    knownErrors.has(error.message)
  ) {
    return error.message
  }

  return fallback
}

export function Support({
  accountId,
  getAccountGeneration,
  isCurrentAccount,
  unreadCounts,
  refreshCycle,
  onUnreadChanged,
  onDone,
}: Props) {
  const [access, setAccess] = useState<SupportAccess | null>(null)
  const [staffView, setStaffView] = useState(false)
  const [threads, setThreads] = useState<SupportThread[]>([])
  const [messages, setMessages] = useState<SupportMessage[]>([])
  const [selectedId, setSelectedId] = useState<string | null>(null)
  const [creating, setCreating] = useState(false)
  const [subject, setSubject] = useState('')
  const [body, setBody] = useState('')
  const [loading, setLoading] = useState(true)
  const [busy, setBusy] = useState(false)
  const [notice, setNotice] = useState<FeedbackMessage | null>(null)
  const [loadError, setLoadError] = useState('')

  const pending = useRef(false)
  const lifetime = useRef(0)
  const requestSequence = useRef(0)
  const lastRefreshCycle = useRef(refreshCycle)

  const submissionRequest = useRef<{
    signature: string
    id: string
  } | null>(null)

  const refresh = useCallback(async (
    requestedStaffView: boolean,
    requestedThreadId: string | null,
    quiet = false,
  ) => {
    const generation = getAccountGeneration()
    const instance = lifetime.current
    const request = ++requestSequence.current

    const current = () =>
      lifetime.current === instance &&
      requestSequence.current === request &&
      isCurrentAccount(accountId, generation)

    if (!current()) return false

    if (!quiet) setLoading(true)
    setLoadError('')

    try {
      const capabilities = await getSupportAccess()

      if (!current()) return false

      const effectiveStaffView =
        requestedStaffView && capabilities.is_staff

      const entries = await getSupportThreads(effectiveStaffView)

      if (!current()) return false

      const threadId =
        requestedThreadId &&
        entries.some(entry => entry.id === requestedThreadId)
          ? requestedThreadId
          : null

      const correspondence = threadId
        ? await getSupportMessages(threadId, effectiveStaffView)
        : []

      if (!current()) return false

      setAccess(capabilities)
      setStaffView(effectiveStaffView)
      setThreads(entries.map(entry =>
        entry.id === threadId
          ? { ...entry, unread: false }
          : entry
      ))
      setSelectedId(threadId)
      setMessages(correspondence)

      if (
        requestedStaffView !== effectiveStaffView ||
        (requestedThreadId !== null && requestedThreadId !== threadId)
      ) {
        submissionRequest.current = null
        setCreating(false)
        setSubject('')
        setBody('')
        setNotice(null)
      }

      if (quiet) {
        setNotice(previous =>
          previous?.severity === 'error' || previous?.severity === 'warning'
  ? previous
  : null
        )
      }

      void onUnreadChanged()

      return true
    } catch (error) {
      if (!current()) return false

      setAccess(null)
      setThreads([])
      setMessages([])
      setSelectedId(null)
      setStaffView(false)
      setLoadError(
        describeError(error, 'Could not load support correspondence'),
      )

      return false
    } finally {
      if (current()) setLoading(false)
    }
  }, [accountId, getAccountGeneration, isCurrentAccount, onUnreadChanged])

  useEffect(() => {
    const instance = ++lifetime.current

    const timer = window.setTimeout(() => {
      void refresh(false, null)
    }, 0)

    return () => {
      window.clearTimeout(timer)
      lifetime.current = instance + 1
      requestSequence.current += 1
    }
  }, [refresh])

  useEffect(() => {
    if (lastRefreshCycle.current === refreshCycle) return

    lastRefreshCycle.current = refreshCycle

    if (loading || busy || creating || pending.current) return

    const timer = window.setTimeout(() => {
      if (!pending.current) {
        void refresh(staffView, selectedId, true)
      }
    }, 0)

    return () => window.clearTimeout(timer)
  }, [
    refreshCycle,
    loading,
    busy,
    creating,
    staffView,
    selectedId,
    refresh,
  ])

  const selected = threads.find(thread => thread.id === selectedId)
  const disabled = loading || busy || !access

  function getSubmissionId(contents: unknown[]): string {
    const signature = JSON.stringify([accountId, ...contents])

    if (submissionRequest.current?.signature !== signature) {
      submissionRequest.current = {
        signature,
        id: crypto.randomUUID(),
      }
    }

    return submissionRequest.current.id
  }

  function resetComposer() {
    submissionRequest.current = null
    setCreating(false)
    setSubject('')
    setBody('')
    setNotice(null)
  }

  function switchView(nextStaffView: boolean) {
    if (disabled || pending.current) return

    resetComposer()
    setSelectedId(null)
    setMessages([])
    setThreads([])
    setStaffView(nextStaffView)

    void refresh(nextStaffView, null)
  }

  function openThread(threadId: string) {
    if (disabled || pending.current) return

    resetComposer()
    setSelectedId(threadId)
    setMessages([])

    void refresh(staffView, threadId)
  }

  function startEnquiry() {
    if (disabled || pending.current || access?.restricted) return

    resetComposer()
    setSelectedId(null)
    setMessages([])
    setCreating(true)
  }

  function backToInbox() {
    if (busy || pending.current) return

    resetComposer()
    setSelectedId(null)
    setMessages([])

    void refresh(staffView, null)
  }

  async function performWrite(
    write: () => Promise<string | null>,
    successMessage: string,
  ) {
    if (disabled || pending.current) return

    const generation = getAccountGeneration()
    const instance = lifetime.current

    const current = () =>
      lifetime.current === instance &&
      isCurrentAccount(accountId, generation)

    if (!current()) return

    pending.current = true
    requestSequence.current += 1
    setBusy(true)
    setNotice(null)

    try {
      const threadId = await write()

      if (!current()) return

      resetComposer()
      setNotice(feedback(successMessage, 'success'))

      const refreshed = await refresh(staffView, threadId)

      if (current() && !refreshed) {
        setNotice(feedback('Saved, but could not refresh correspondence', 'warning'))
      }
    } catch (error) {
      if (current()) {
        setNotice(feedback(
          describeError(
            error,
            'Could not confirm the operation. Refresh before trying again',
          ),
          'error',
        ))
      }
    } finally {
      pending.current = false

      if (current()) setBusy(false)
    }
  }

  async function submitEnquiry() {
    const cleanedSubject = subject.trim()
    const cleanedBody = body.trim()

    if (
      !creating ||
      staffView ||
      access?.restricted ||
      !cleanedSubject ||
      !cleanedBody
    ) return

    await performWrite(
      () => createSupportThread(
        cleanedSubject,
        cleanedBody,
        getSubmissionId([
          'enquiry',
          cleanedSubject,
          cleanedBody,
        ]),
      ),
      'Enquiry submitted successfully',
    )
  }

  async function submitReply() {
    const cleanedBody = body.trim()

    if (
      !selected ||
      selected.closed_at ||
      !cleanedBody ||
      (!staffView && access?.restricted)
    ) return

    const threadId = selected.id

    await performWrite(async () => {
      const requestId = getSubmissionId([
        'reply',
        threadId,
        staffView,
        cleanedBody,
      ])

      await sendSupportMessage(
        threadId,
        cleanedBody,
        staffView,
        requestId,
      )

      return threadId
    }, 'Message sent successfully')
  }

  async function changeClosedStatus() {
    if (!staffView || !access?.is_staff || !selected) return

    const threadId = selected.id
    const closed = selected.closed_at === null

    await performWrite(async () => {
      await setSupportThreadClosed(threadId, closed)
      return threadId
    }, closed ? 'Enquiry closed' : 'Enquiry reopened')
  }

  async function changeRestriction() {
    if (!staffView || !access?.is_staff || !selected?.owner_id) return

    const threadId = selected.id
    const ownerId = selected.owner_id
    const restricted = !selected.owner_restricted

    if (
      restricted &&
      !window.confirm('Restrict this account from submitting support messages?')
    ) return

    await performWrite(async () => {
      await setSupportRestriction(ownerId, restricted)
      return threadId
    }, restricted ? 'Support submissions restricted' : 'Support restriction removed')
  }

  return (
    <main className="app-shell">
      <section className="auth-panel list-panel support-panel">
        <div className="list-header">
          <h1>Support</h1>

          <button
            type="button"
            className="secondary-button compact-button"
            disabled={busy}
            onClick={onDone}
          >
            Done
          </button>
        </div>

        {access?.is_staff && (
          <div className="support-actions">
            <button
              type="button"
              className="secondary-button compact-button"
              aria-pressed={!staffView}
              disabled={disabled}
              onClick={() => switchView(false)}
            >
              My enquiries
              {unreadCounts.personal > 0 && (
                <span
                  className="unread-count"
                  aria-label={`${unreadCounts.personal} unread enquiries`}
                >
                  {unreadCounts.personal}
                </span>
              )}
            </button>

            <button
              type="button"
              className="secondary-button compact-button"
              aria-pressed={staffView}
              disabled={disabled}
              onClick={() => switchView(true)}
            >
              Support administration
              {unreadCounts.staff > 0 && (
                <span
                  className="unread-count"
                  aria-label={`${unreadCounts.staff} unread enquiries`}
                >
                  {unreadCounts.staff}
                </span>
              )}
            </button>
          </div>
        )}

        {loading && (
          <p className="secondary">Loading support correspondence</p>
        )}

        {loadError && (
          <>
            <Feedback message={loadError} />
            <button
              type="button"
              className="secondary-button compact-button"
              disabled={loading || busy}
              onClick={() => void refresh(staffView, selectedId)}
            >
              Retry
            </button>
          </>
        )}

        {access && !loading && (
          <>
            {!staffView && access.restricted && (
              <p className="message">
                Support submissions are restricted for this account
              </p>
            )}

            {creating ? (
              <form
                className="support-composer"
                onSubmit={event => {
                  event.preventDefault()
                  void submitEnquiry()
                }}
              >
                <h2>New enquiry</h2>

                <label htmlFor="support-subject">Subject</label>
                <input
                  id="support-subject"
                  value={subject}
                  maxLength={100}
                  disabled={disabled}
                  onChange={event => setSubject(event.target.value)}
                  required
                />

                <label htmlFor="support-message">Message</label>
                <textarea
                  id="support-message"
                  value={body}
                  rows={5}
                  maxLength={3000}
                  disabled={disabled}
                  onChange={event => setBody(event.target.value)}
                  required
                />

                <div className="support-actions">
                  <button
                    type="button"
                    className="secondary-button compact-button"
                    disabled={disabled}
                    onClick={resetComposer}
                  >
                    Cancel
                  </button>

                  <button
                    type="submit"
                    disabled={
                      disabled ||
                      access.restricted ||
                      !subject.trim() ||
                      !body.trim()
                    }
                  >
                    {busy ? 'Submitting' : 'Submit enquiry'}
                  </button>
                </div>
              </form>
            ) : selected ? (
              <>
                <div className="support-actions">
                  <button
                    type="button"
                    className="secondary-button compact-button"
                    disabled={disabled}
                    onClick={backToInbox}
                  >
                    Back to enquiries
                  </button>

                  <button
                    type="button"
                    className="secondary-button compact-button"
                    disabled={disabled}
                    onClick={() => {
                      setNotice(null)
                      void refresh(staffView, selected.id)
                    }}
                  >
                    Refresh
                  </button>
                </div>

                <h2>{selected.subject}</h2>

                {staffView && (
                  <div className="support-account">
                    <strong>{selected.owner_display_name || 'Account'}</strong>
                    <p className="secondary">{selected.owner_email}</p>

                    {selected.owner_restricted && (
                      <p className="message">Support submissions restricted</p>
                    )}

                    <div className="support-actions">
                      <button
                        type="button"
                        className="secondary-button compact-button"
                        disabled={disabled}
                        onClick={() => void changeClosedStatus()}
                      >
                        {selected.closed_at ? 'Reopen enquiry' : 'Close enquiry'}
                      </button>

                      <button
                        type="button"
                        className="secondary-button compact-button"
                        disabled={disabled}
                        onClick={() => void changeRestriction()}
                      >
                        {selected.owner_restricted
                          ? 'Remove restriction'
                          : 'Restrict submissions'}
                      </button>
                    </div>
                  </div>
                )}

                <div className="support-correspondence">
                  {messages.map(message => (
                    <article
                      key={message.id}
                      className={`support-message${message.from_support ? ' from-support' : ''}`}
                    >
                      <div className="support-message-heading">
                        <strong>
                          {message.from_support
                            ? 'GoListGo Support'
                            : staffView
                              ? selected.owner_display_name || 'User'
                              : 'You'}
                        </strong>

                        <time dateTime={message.created_at}>
                          {dateFormatter.format(new Date(message.created_at))}
                        </time>
                      </div>

                      <p>{message.body}</p>
                    </article>
                  ))}
                </div>

                {selected.closed_at ? (
                  <p className="secondary">This enquiry is closed</p>
                ) : (staffView || !access.restricted) && (
                  <form
                    className="support-composer"
                    onSubmit={event => {
                      event.preventDefault()
                      void submitReply()
                    }}
                  >
                    <label htmlFor="support-reply">Reply</label>

                    <textarea
                      id="support-reply"
                      rows={4}
                      maxLength={3000}
                      value={body}
                      disabled={disabled}
                      onChange={event => setBody(event.target.value)}
                      required
                    />

                    <div className="support-actions">
                      <button
                        type="submit"
                        disabled={disabled || !body.trim()}
                      >
                        {busy ? 'Sending' : 'Send reply'}
                      </button>
                    </div>
                  </form>
                )}
              </>
            ) : (
              <>
                <div className="support-actions">
                  {!staffView && !access.restricted && (
                    <button
                      type="button"
                      disabled={disabled}
                      onClick={startEnquiry}
                    >
                      New enquiry
                    </button>
                  )}

                  <button
                    type="button"
                    className="secondary-button compact-button"
                    disabled={disabled}
                    onClick={() => {
                      setNotice(null)
                      void refresh(staffView, null)
                    }}
                  >
                    Refresh
                  </button>
                </div>

                {!threads.length && (
                  <p className="secondary">No support enquiries</p>
                )}

                <div className="support-threads">
                  {threads.map(thread => (
                    <button
                      key={thread.id}
                      type="button"
                      className={`support-thread${thread.unread ? ' unread' : ''}`}
                      disabled={disabled}
                      onClick={() => openThread(thread.id)}
                    >
                      <span className="support-thread-heading">
                        <strong>{thread.subject}</strong>
                        <span>
                          {thread.unread && (
                            <span className="support-unread-indicator">
                              Unread
                            </span>
                          )}
                          {thread.closed_at ? 'Closed' : 'Open'}
                        </span>
                      </span>

                      {staffView && (
                        <span className="support-thread-account">
                          {thread.owner_display_name || thread.owner_email}
                        </span>
                      )}

                      <span className="support-thread-preview">
                        {thread.latest_from_support
                          ? 'Support: '
                          : ''}
                        {thread.latest_message}
                      </span>

                      <time dateTime={thread.updated_at}>
                        {dateFormatter.format(new Date(thread.updated_at))}
                      </time>
                    </button>
                  ))}
                </div>
              </>
            )}
          </>
        )}

        {notice && (
          <Feedback
            message={notice}
            className={notice.severity === 'success' ? 'support-success' : undefined}
          >
            {notice.severity === 'success' && (
              <svg
                width="18"
                height="18"
                viewBox="0 0 24 24"
                fill="none"
                stroke="currentColor"
                strokeWidth="2"
                strokeLinecap="round"
                strokeLinejoin="round"
                aria-hidden="true"
              >
                <circle cx="12" cy="12" r="9" />
                <path d="m8 12 3 3 5-6" />
              </svg>
            )}
          </Feedback>
        )}
      </section>
    </main>
  )
}