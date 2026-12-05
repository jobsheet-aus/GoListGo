import { feedback, type FeedbackMessage } from '../feedback'
import { useEffect, useRef, useState } from 'react'
import type { Session } from '@supabase/supabase-js'
import { supabase } from '../lib/supabase'

type AuthStep = 'email' | 'code'

export function useAuth(
  onAccountChange: (accountId: string | null) => void,
  onInvalidateRequests: () => void,
) {
  const [session, setSession] = useState<Session | null>(null)
  const [authReady, setAuthReady] = useState(false)
  const [authStep, setAuthStep] = useState<AuthStep>('email')
  const [email, setEmail] = useState('')
  const [code, setCode] = useState('')
  const [busy, setBusy] = useState(false)
  const operationPending = useRef(false)
  const [message, setMessage] = useState<FeedbackMessage | null>(null)

  useEffect(() => {
    let active = true
    let receivedAuthEvent = false
    function applySession(nextSession: Session | null) {
      if (!active) return
      onAccountChange(nextSession?.user.id ?? null)
      setSession(nextSession)
      setAuthReady(true)
    }
    const { data: { subscription } } = supabase.auth.onAuthStateChange(
      (_event, nextSession) => {
        receivedAuthEvent = true
        applySession(nextSession)
      },
    )
    void supabase.auth.getSession().then(({ data, error }) => {
      if (!active || receivedAuthEvent) return

      if (error) throw error
      applySession(data.session)
    }).catch(() => {
      if (!active || receivedAuthEvent) return

      applySession(null)
      setMessage(feedback('Could not restore your session', 'error'))
    })
    return () => {
      active = false
      onInvalidateRequests()
      subscription.unsubscribe()
    }
  }, [onAccountChange, onInvalidateRequests])

  async function runAuthOperation(
    failureMessage: string,
    operation: () => Promise<void>,
  ) {
    if (operationPending.current) return

    operationPending.current = true
    setBusy(true)
    setMessage(null)

    try {
      await operation()
    } catch {
      setMessage(feedback(failureMessage, 'error'))
    } finally {
      operationPending.current = false
      setBusy(false)
    }
  }

  async function requestOtp() {
    const trimmedEmail = email.trim()
    if (!trimmedEmail) return

    await runAuthOperation(
      'Could not send the verification code',
      async () => {
        const { error } = await supabase.auth.signInWithOtp({
          email: trimmedEmail,
        })

        if (error) throw error

        setEmail(trimmedEmail)
        setCode('')
        setAuthStep('code')
      },
    )
  }

  async function verifyOtp() {
    const trimmedCode = code.trim()
    if (!/^\d{6}$/.test(trimmedCode)) return

    await runAuthOperation(
      'Could not verify the code',
      async () => {
        const { error } = await supabase.auth.verifyOtp({
          email,
          token: trimmedCode,
          type: 'email',
        })

        if (error) throw error

        setCode('')
      },
    )
  }

  async function signOut() {
    await runAuthOperation(
      'Could not sign out',
      async () => {
        const { error } = await supabase.auth.signOut()

        if (error) throw error

        setAuthStep('email')
        setCode('')
      },
    )
  }

  async function deleteAccount(expectedAccountId: string): Promise<string | null> {
    if (operationPending.current || session?.user.id !== expectedAccountId) {
      return 'Account is no longer available'
    }

    operationPending.current = true
    setBusy(true)
    setMessage(null)

    try {
      const { data: current, error: sessionError } =
        await supabase.auth.getSession()

      if (sessionError || current.session?.user.id !== expectedAccountId) {
        return 'Account has changed. Sign in again before deleting your account'
      }

      const { data, error } = await supabase.functions.invoke('delete-account', {
        headers: {
          Authorization: `Bearer ${current.session.access_token}`,
        },
        body: {},
      })

      if (error) {
        const context = (error as { context?: unknown }).context

        if (context instanceof Response) {
          const result = await context.json().catch(() => null)

          if (result?.code === 'ACCOUNT_REMOVAL_INCOMPLETE') {
            return 'Your online data was deleted, but account removal could not be confirmed. You can retry account deletion'
          }
        }

        return 'Could not confirm account deletion. Some data may have been removed'
      }

      if (data?.deleted !== true) {
        return 'Could not confirm account deletion'
      }

      const { data: latest, error: latestError } =
        await supabase.auth.getSession()

      if (latestError) {
        return 'Account deleted, but session cleanup could not be confirmed. Please sign out'
      }

      if (latest.session?.user.id === expectedAccountId) {
        const { error: signOutError } =
          await supabase.auth.signOut({ scope: 'local' })

        if (signOutError) {
          return 'Account deleted, but session cleanup failed. Please sign out'
        }
      } else if (latest.session) {
        return null
      }

      setAuthStep('email')
      setEmail('')
      setCode('')
      setMessage(feedback('Your GoListGo account has been deleted', 'success'))

      return null
    } catch {
      return 'Could not confirm account deletion. Some data may have been removed'
    } finally {
      operationPending.current = false
      setBusy(false)
    }
  }

  function useAnotherEmail() {
    if (operationPending.current) return

    setAuthStep('email')
    setCode('')
    setMessage(null)
  }

  return {
    session, authReady, authStep, email, code, busy, message,
    setEmail, setCode, requestOtp, verifyOtp, signOut, deleteAccount, useAnotherEmail,
  }
}
