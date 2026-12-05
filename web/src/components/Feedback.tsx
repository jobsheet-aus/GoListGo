import type { ReactNode } from 'react'
import { feedback, type FeedbackMessage } from '../feedback'

type Props = {
  message: FeedbackMessage | string | null
  className?: string
  children?: ReactNode
}

export function Feedback({ message, className, children }: Props) {
  if (!message) return null

  const value = typeof message === 'string'
    ? feedback(message, 'error')
    : message

  return (
    <p
      className={`message message-${value.severity}${className ? ` ${className}` : ''}`}
      role={value.severity === 'error' ? 'alert' : 'status'}
    >
      {children}
      {value.text}
    </p>
  )
}
