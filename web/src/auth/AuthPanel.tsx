import { Feedback } from '../components/Feedback'
import { useEffect, useRef } from 'react'
import type { useAuth } from './useAuth'

type AuthPanelProps = Pick<ReturnType<typeof useAuth>,
  'authReady' | 'authStep' | 'email' | 'code' | 'busy' | 'message' |
  'setEmail' | 'setCode' | 'requestOtp' | 'verifyOtp' | 'useAnotherEmail'
> & { invitationSignIn?: boolean }

export function AuthPanel({
  authReady, authStep, email, code, busy, message,
  setEmail, setCode, requestOtp, verifyOtp, useAnotherEmail, invitationSignIn,
}: AuthPanelProps) {
  const codeInputRef = useRef<HTMLInputElement>(null)

  useEffect(() => {
    if (authReady && authStep !== 'email' && !busy) {
      codeInputRef.current?.focus()
    }
  }, [authReady, authStep, busy])

  if (!authReady) {
    return (
      <main className="app-shell">
        <section className="auth-panel">
          <h1>GoListGo</h1>
          <p>Loading</p>
        </section>
      </main>
    )
  }

  return (
    <main className="app-shell">
      <section className="auth-panel">
        <h1>GoListGo</h1>

        {authStep === 'email' ? (
          <>
            <p className="secondary">
              {invitationSignIn
                ? 'Sign in using the email address that received your invitation'
                : 'Sign in to access your online lists'}
            </p>

            <label htmlFor="email">
              Email address
            </label>

            <input
              id="email"
              type="email"
              autoComplete="email"
              enterKeyHint="go"
              value={email}
              disabled={busy}
              onChange={(event) => setEmail(event.target.value)}
              onKeyDown={(event) => {
                if (event.key === 'Enter') {
                  void requestOtp()
                }
              }}
            />

            <button
              type="button"
              disabled={busy || !email.trim()}
              onClick={() => void requestOtp()}
            >
              {busy ? 'Sending' : 'Send code'}
            </button>
          </>
        ) : (
          <>
            <p className="secondary">
              Enter the six-digit code sent to {email}
            </p>

            <label htmlFor="code">
              Verification code
            </label>

            <input
              id="code"
              ref={codeInputRef}
              type="text"
              inputMode="numeric"
              autoComplete="one-time-code"
              enterKeyHint="go"
              maxLength={6}
              value={code}
              disabled={busy}
              onChange={(event) => {
                setCode(
                  event.target.value
                    .replace(/\D/g, '')
                    .slice(0, 6),
                )
              }}
              onKeyDown={(event) => {
                if (event.key === 'Enter' && code.length === 6) {
                  void verifyOtp()
                }
              }}
            />

            <button
              type="button"
              disabled={busy || code.length !== 6}
              onClick={() => void verifyOtp()}
            >
              {busy ? 'Signing in' : 'Sign in'}
            </button>

            <button
              type="button"
              className="secondary-button"
              disabled={busy}
              onClick={useAnotherEmail}
            >
              Use another email address
            </button>
          </>
        )}

        {message && (
          <Feedback message={message} />
        )}

        <nav className="auth-footer" aria-label="GoListGo information">
          <a href="https://golistgo.net">Home</a>
          <a href="https://golistgo.net/privacy.html">Privacy</a>
          <a href="https://golistgo.net/terms.html">Terms</a>
          <a href="https://golistgo.net/support.html">Support</a>
        </nav>
      </section>
    </main>
  )
}
