const invitationDateFormatter = new Intl.DateTimeFormat(
  'en-AU',
  { dateStyle: 'long' },
)

export function formatInvitationDate(value: string): string {
  return invitationDateFormatter.format(new Date(value))
}
