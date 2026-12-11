import { useLayoutEffect, useRef } from 'react'

const ITEM_MOVEMENT_MS = 300

type Position = {
  top: number
  element: HTMLElement
}

export function useAnimatedItemPlacement() {
  const containerRef = useRef<HTMLDivElement>(null)

  const previousPositions = useRef(
    new Map<string, Position>(),
  )

  const animations = useRef(
    new Map<string, Animation>(),
  )

  useLayoutEffect(() => {
    const container = containerRef.current
    const running = animations.current

    if (!container) {
      for (const animation of running.values()) {
        animation.cancel()
      }

      running.clear()
      previousPositions.current.clear()
      return
    }

    const reducedMotion = window.matchMedia(
      '(prefers-reduced-motion: reduce)',
    ).matches

    const previous = previousPositions.current
    const next = new Map<string, Position>()
    const containerTop = container.getBoundingClientRect().top

    const rows = Array.from(
      container.querySelectorAll<HTMLElement>(
        ':scope > [data-reorder-id]',
      ),
    )

    // Cancel only animations owned by this hook.
    for (const row of rows) {
      const id = row.dataset.reorderId

      if (!id) continue

      const animation = running.get(id)

      if (animation) {
        animation.cancel()
        running.delete(id)
      }

      next.set(id, {
        top: row.getBoundingClientRect().top - containerTop,
        element: row,
      })
    }

    previousPositions.current = next

    for (const [id, animation] of running) {
      if (!next.has(id)) {
        animation.cancel()
        running.delete(id)
      }
    }

    if (reducedMotion || typeof Element.prototype.animate !== 'function') {
      return
    }

    const previousOrder = [...previous.keys()]
    const nextOrder = [...next.keys()]

    const orderChanged =
      previousOrder.length !== nextOrder.length ||
      previousOrder.some((id, index) => id !== nextOrder[index])

    if (!orderChanged) return

    for (const [id, position] of next) {
      const old = previous.get(id)

      if (!old || old.element !== position.element) continue

      const displacement = old.top - position.top

      if (Math.abs(displacement) < 1) continue

      const animation = position.element.animate(
        [
          { transform: `translateY(${displacement}px)` },
          { transform: 'translateY(0)' },
        ],
        {
          duration: ITEM_MOVEMENT_MS,
          easing: 'cubic-bezier(0.2, 0.75, 0.25, 1)',
        },
      )

      running.set(id, animation)

      animation.onfinish = () => {
        if (running.get(id) === animation) {
          running.delete(id)
        }
      }
    }
  })

  useLayoutEffect(() => {
    const running = animations.current

    return () => {
      for (const animation of running.values()) {
        animation.cancel()
      }

      running.clear()
    }
  }, [])

  return containerRef
}
