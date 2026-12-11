import { useLayoutEffect, useRef } from 'react'

const ITEM_MOVEMENT_MS = 450

type Position = {
  top: number
  group: string
  element: HTMLElement
}

function verticalTranslation(element: HTMLElement): number {
  const transform = getComputedStyle(element).transform

  if (transform === 'none') return 0

  return new DOMMatrixReadOnly(transform).m42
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

    const previous = previousPositions.current
    const next = new Map<string, Position>()

    const rows = Array.from(
      container.querySelectorAll<HTMLElement>(
        ':scope > [data-reorder-id]',
      ),
    )

    // offsetTop describes the actual layout position,
    // independently of any running transform animation.
    for (const row of rows) {
      const id = row.dataset.reorderId

      if (!id) continue

      next.set(id, {
        top: row.offsetTop,
        group: row.dataset.reorderGroup ?? '',
        element: row,
      })
    }

    previousPositions.current = next

    // Remove animations belonging to deleted items.
    for (const [id, animation] of running) {
      if (!next.has(id)) {
        animation.cancel()
        running.delete(id)
      }
    }

    const reducedMotion = window.matchMedia(
      '(prefers-reduced-motion: reduce)',
    ).matches

    if (
      reducedMotion ||
      typeof Element.prototype.animate !== 'function'
    ) {
      for (const animation of running.values()) {
        animation.cancel()
      }

      running.clear()
      return
    }

    const previousOrder = [...previous.keys()]
    const nextOrder = [...next.keys()]

    const orderChanged =
      previousOrder.length !== nextOrder.length ||
      previousOrder.some((id, index) => id !== nextOrder[index])

    // Unrelated React renders must not interrupt movement.
    if (!orderChanged) return

    const movements = []

    // Read current animation positions before changing anything.
    for (const [id, position] of next) {
      const old = previous.get(id)

      if (!old || old.element !== position.element) continue

      const animation = running.get(id)

      const translation = animation
        ? verticalTranslation(position.element)
        : 0

      const displacement =
        old.top + translation - position.top

      movements.push({
        id,
        position,
        animation,
        displacement,
        completionChanged: old.group !== position.group,
      })
    }

    // Retarget movement smoothly if the order changes again
    // before an earlier animation has completed.
    for (const movement of movements) {
      const {
        id,
        position,
        animation,
        displacement,
        completionChanged,
      } = movement

      if (animation) {
        animation.cancel()
        running.delete(id)
      }

      if (Math.abs(displacement) < 1) continue

      const layer = completionChanged ? '2' : '1'

      const nextAnimation = position.element.animate(
        [
          {
            transform: `translateY(${displacement}px)`,
            zIndex: layer,
          },
          {
            transform: 'translateY(0)',
            zIndex: layer,
          },
        ],
        {
          duration: ITEM_MOVEMENT_MS,
          easing: 'cubic-bezier(0.25, 0.1, 0.25, 1)',
        },
      )

      running.set(id, nextAnimation)

      nextAnimation.onfinish = () => {
        if (running.get(id) === nextAnimation) {
          running.delete(id)
        }
      }
    }
  })

  useLayoutEffect(() => {
    const running = animations.current
    const positions = previousPositions.current

    return () => {
      for (const animation of running.values()) {
        animation.cancel()
      }

      running.clear()
      positions.clear()
    }
  }, [])

  return containerRef
}
