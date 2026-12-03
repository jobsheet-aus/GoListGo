import test from 'node:test'
import assert from 'node:assert/strict'
import { moveEntry, sameOrder } from '../src/lists/ordering.ts'

const entries = [
  { id: 'a', completed: false },
  { id: 'b', completed: false },
  { id: 'c', completed: false },
  { id: 'd', completed: true },
  { id: 'e', completed: true },
]

const ids = values => values.map(value => value.id)

test('move an item down', () => {
  assert.deepEqual(
    ids(moveEntry(entries, 'a', 'c')),
    ['b', 'c', 'a', 'd', 'e'],
  )
})

test('move an item up', () => {
  assert.deepEqual(
    ids(moveEntry(entries, 'c', 'a')),
    ['c', 'a', 'b', 'd', 'e'],
  )
})

test('completed items can be reordered', () => {
  assert.deepEqual(
    ids(moveEntry(entries, 'e', 'd')),
    ['a', 'b', 'c', 'e', 'd'],
  )
})

test('items cannot move between completion groups', () => {
  assert.deepEqual(moveEntry(entries, 'a', 'd'), entries)
  assert.deepEqual(moveEntry(entries, 'd', 'a'), entries)
})

test('missing entries and unchanged moves are harmless', () => {
  assert.deepEqual(moveEntry(entries, 'missing', 'a'), entries)
  assert.deepEqual(moveEntry(entries, 'a', 'missing'), entries)
  assert.deepEqual(moveEntry(entries, 'a', 'a'), entries)
})

test('personal list ordering uses the same utility', () => {
  const lists = [{ id: 'a' }, { id: 'b' }, { id: 'c' }]

  assert.deepEqual(
    ids(moveEntry(lists, 'c', 'a')),
    ['c', 'a', 'b'],
  )
})

test('reordering does not mutate the original array', () => {
  moveEntry(entries, 'a', 'c')
  assert.deepEqual(ids(entries), ['a', 'b', 'c', 'd', 'e'])
})

test('order comparison detects concurrent changes', () => {
  assert.equal(sameOrder(entries, [...entries]), true)
  assert.equal(sameOrder(entries, moveEntry(entries, 'a', 'c')), false)
  assert.equal(sameOrder(entries, entries.slice(1)), false)

  const changed = entries.map(entry =>
    entry.id === 'a' ? { ...entry, completed: true } : entry,
  )

  assert.equal(sameOrder(entries, changed), false)
})