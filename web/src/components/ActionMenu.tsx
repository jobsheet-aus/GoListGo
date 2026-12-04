import { useEffect, useRef, useState } from 'react'

type MenuAction = {
  label: string
  onSelect: () => void
  disabled?: boolean
  destructive?: boolean
  unreadCount?: number
}

type ActionMenuProps = {
  label: string
  actions: MenuAction[]
  disabled?: boolean
  icon?: 'more' | 'account'
  unreadCount?: number
}

export function ActionMenu({
  label,
  actions,
  disabled = false,
  icon = 'more',
  unreadCount = 0,
}: ActionMenuProps) {
  const [open, setOpen] = useState(false)
  const containerRef = useRef<HTMLDivElement>(null)
  const triggerRef = useRef<HTMLButtonElement>(null)

  useEffect(() => {
    if (!open) return

    function handlePointer(event: PointerEvent) {
      if (!containerRef.current?.contains(event.target as Node)) {
        setOpen(false)
      }
    }

    function handleKey(event: KeyboardEvent) {
      if (event.key === 'Escape') {
        setOpen(false)
        triggerRef.current?.focus()
      }
    }

    document.addEventListener('pointerdown', handlePointer)
    document.addEventListener('keydown', handleKey)

    return () => {
      document.removeEventListener('pointerdown', handlePointer)
      document.removeEventListener('keydown', handleKey)
    }
  }, [open])

  return (
    <div
      className="action-menu"
      ref={containerRef}
      onBlur={(event) => {
        if (!event.currentTarget.contains(event.relatedTarget)) {
          setOpen(false)
        }
      }}
    >
      <button
        ref={triggerRef}
        type="button"
        className="action-menu-trigger"
        aria-label={unreadCount > 0 ? `${label}, ${unreadCount} unread enquiries` : label}
        title={unreadCount > 0 ? `${label}, ${unreadCount} unread enquiries` : label}
        aria-expanded={open && !disabled}
        disabled={disabled}
        onClick={() => setOpen(current => !current)}
      >
        <svg
          width="20"
          height="20"
          viewBox="0 0 24 24"
          fill="none"
          stroke="currentColor"
          strokeWidth="1.6"
          strokeLinecap="round"
          strokeLinejoin="round"
          aria-hidden="true"
        >
          {icon === 'account' ? (
            <>
              <circle cx="12" cy="8" r="4" />
              <path d="M4 21v-2a8 8 0 0 1 16 0v2" />
            </>
          ) : (
            <>
              <circle cx="12" cy="5" r="1" />
              <circle cx="12" cy="12" r="1" />
              <circle cx="12" cy="19" r="1" />
            </>
          )}
        </svg>

        {icon === 'account' && (
          <span className="action-menu-trigger-label">{label}</span>
        )}

        {unreadCount > 0 && (
          <span className="unread-count" aria-hidden="true">
            {unreadCount}
          </span>
        )}
      </button>

      {open && !disabled && (
        <div className="action-menu-dropdown">
          {actions.map(action => (
            <button
              key={action.label}
              type="button"
              className={`action-menu-option${action.destructive ? ' destructive' : ''}`}
              disabled={action.disabled}
              onClick={() => {
                setOpen(false)
                triggerRef.current?.focus()
                action.onSelect()
              }}
            >
              {action.label}

              {!!action.unreadCount && action.unreadCount > 0 && (
                <span
                  className="unread-count"
                  aria-label={`${action.unreadCount} unread enquiries`}
                >
                  {action.unreadCount}
                </span>
              )}
            </button>
          ))}
        </div>
      )}
    </div>
  )
}