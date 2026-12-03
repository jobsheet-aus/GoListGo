import { useRef, useState } from 'react'

type DragHandleProps = {
  id: string
  label: string
  group: string
  disabled?: boolean
  onMove: (movedId: string, targetId: string) => void
}

export function DragHandle({
  id,
  label,
  group,
  disabled = false,
  onMove,
}: DragHandleProps) {
  const [dragging, setDragging] = useState(false)
  const targetRef = useRef<HTMLElement | null>(null)
  const pointerRef = useRef<number | null>(null)

  function clearTarget() {
    targetRef.current?.classList.remove(
      'reorder-target',
      'reorder-target-before',
      'reorder-target-after',
    )
    targetRef.current = null
  }

  function finishDrag() {
    clearTarget()
    pointerRef.current = null
    setDragging(false)
  }

  return (
    <button
      type="button"
      className={`drag-handle${dragging ? ' dragging' : ''}`}
      aria-label={`Reorder ${label}`}
      title="Drag to reorder, or use the arrow keys"
      disabled={disabled}
      onPointerDown={event => {
        if (disabled || event.button !== 0 || !event.isPrimary) return

        event.preventDefault()
        event.currentTarget.focus()
        event.currentTarget.setPointerCapture(event.pointerId)
        pointerRef.current = event.pointerId
        setDragging(true)
      }}
      onPointerMove={event => {
        if (pointerRef.current !== event.pointerId) return

        const target = document
          .elementFromPoint(event.clientX, event.clientY)
          ?.closest<HTMLElement>('[data-reorder-id]')

        if (targetRef.current === target) return

        clearTarget()

        if (
          target &&
          target.dataset.reorderGroup === group &&
          target.dataset.reorderId !== id
        ) {
          const source = event.currentTarget.closest<HTMLElement>('[data-reorder-id]')

          if (!source) return

          const movingDown = Boolean(
            source.compareDocumentPosition(target) &
            Node.DOCUMENT_POSITION_FOLLOWING,
          )

          targetRef.current = target
          target.classList.add(
            'reorder-target',
            movingDown ? 'reorder-target-after' : 'reorder-target-before',
          )
        }
      }}
      onPointerUp={event => {
        if (pointerRef.current !== event.pointerId) return

        const targetId = targetRef.current?.dataset.reorderId

        finishDrag()

        if (targetId && !disabled) {
          onMove(id, targetId)
        }
      }}
      onPointerCancel={finishDrag}
      onLostPointerCapture={finishDrag}
      onKeyDown={event => {
        if (event.key === 'Escape') {
          finishDrag()
          return
        }

        if (event.key !== 'ArrowUp' && event.key !== 'ArrowDown') return

        event.preventDefault()

        const rows = Array.from(
          document.querySelectorAll<HTMLElement>('[data-reorder-id]'),
        ).filter(row => row.dataset.reorderGroup === group)

        const index = rows.findIndex(row => row.dataset.reorderId === id)

        if (index < 0) return

        const target = rows[index + (event.key === 'ArrowUp' ? -1 : 1)]
        const targetId = target?.dataset.reorderId

        if (targetId && !disabled) {
          onMove(id, targetId)
        }
      }}
    >
      <svg
        width="16"
        height="20"
        viewBox="0 0 16 20"
        fill="currentColor"
        aria-hidden="true"
      >
        <circle cx="5" cy="4" r="1.5" />
        <circle cx="11" cy="4" r="1.5" />
        <circle cx="5" cy="10" r="1.5" />
        <circle cx="11" cy="10" r="1.5" />
        <circle cx="5" cy="16" r="1.5" />
        <circle cx="11" cy="16" r="1.5" />
      </svg>
    </button>
  )
}