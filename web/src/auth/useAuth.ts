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
  const [message, setMessage] = useState('')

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
      setMessage('Could not restore your session')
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
    setMessage('')

    try {
      await operation()
    } catch {
      setMessage(failureMessage)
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

  function useAnotherEmail() {
    if (operationPending.current) return

    setAuthStep('email')
    setCode('')
    setMessage('')
  }

  return {
    session, authReady, authStep, email, code, busy, message,
    setEmail, setCode, requestOtp, verifyOtp, signOut, useAnotherEmail,
  }
}
