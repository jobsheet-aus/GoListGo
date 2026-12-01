export function OnlineListStatus() {
  return (
    <span
      className="online-list-status"
      role="img"
      aria-label="Online list"
      title="Online list"
    >
      <svg
        viewBox="0 0 24 24"
        aria-hidden="true"
        focusable="false"
      >
        <path
          d="M10.6 13.4a4 4 0 0 0 5.66 0l2.12-2.12a4 4 0 0 0-5.66-5.66L11.5 6.84"
          fill="none"
          stroke="currentColor"
          strokeWidth="2"
          strokeLinecap="round"
        />
        <path
          d="M13.4 10.6a4 4 0 0 0-5.66 0l-2.12 2.12a4 4 0 0 0 5.66 5.66l1.22-1.22"
          fill="none"
          stroke="currentColor"
          strokeWidth="2"
          strokeLinecap="round"
        />
      </svg>
    </span>
  )
}

export function OnlineListName({ name }: { name: string }) {
  return (
    <span className="list-name-with-status">
      <span>{name}</span>
      <OnlineListStatus />
    </span>
  )
}
