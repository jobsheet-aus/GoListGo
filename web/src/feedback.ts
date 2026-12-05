export type MessageSeverity =
  'success' | 'info' | 'warning' | 'error'

export type FeedbackMessage = {
  text: string
  severity: MessageSeverity
}

export function feedback(
  text: string,
  severity: MessageSeverity,
): FeedbackMessage {
  return { text, severity }
}
