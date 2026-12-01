import { useEffect, useState } from 'react'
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
    void supabase.auth.getSession().then(({ data }) => {
      if (!receivedAuthEvent) applySession(data.session)
    })
    return () => {
      active = false
      onInvalidateRequests()
      subscription.unsubscribe()
    }
  }, [onAccountChange, onInvalidateRequests])

  async function requestOtp() {
    const trimmedEmail = email.trim()

    if (!trimmedEmail) {
      return
    }

    setBusy(true)
    setMessage('')

    const { error } = await supabase.auth.signInWithOtp({
      email: trimmedEmail,
    })

    setBusy(false)

    if (error) {
      setMessage('Could not send the verification code')
      return
    }

    setEmail(trimmedEmail)
    setCode('')
    setAuthStep('code')
  }

  async function verifyOtp() {
    const trimmedCode = code.trim()

    if (!trimmedCode) {
      return
    }

    setBusy(true)
    setMessage('')

    const { error } = await supabase.auth.verifyOtp({
      email,
      token: trimmedCode,
      type: 'email',
    })

    setBusy(false)

    if (error) {
      setMessage('Could not verify the code')
      return
    }

    setCode('')
  }

  async function signOut() {
    setBusy(true)
    setMessage('')

    const { error } = await supabase.auth.signOut()

    setBusy(false)

    if (error) {
      setMessage('Could not sign out')
      return
    }

    setAuthStep('email')
    setCode('')
  }

  function useAnotherEmail() {
    setAuthStep('email')
    setCode('')
    setMessage('')
  }

  return {
    session, authReady, authStep, email, code, busy, message,
    setEmail, setCode, requestOtp, verifyOtp, signOut, useAnotherEmail,
  }
}
