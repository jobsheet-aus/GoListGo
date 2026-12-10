import { test } from 'node:test'
import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import ts from 'typescript'

const source = readFileSync(new URL('../src/lists/mutationSupport.ts', import.meta.url), 'utf8')
const { outputText } = ts.transpileModule(source, {
  compilerOptions: { module: ts.ModuleKind.ESNext, target: ts.ScriptTarget.ES2022 },
})
const { normaliseQuantity, createMutationGate } = await import('data:text/javascript,' + encodeURIComponent(outputText))

test('quantity preserves existing integer normalisation', () => {
  for (const [input, expected] of [[' 12 ', 12], ['+3', 3], ['2147483647', 2147483647], ['2147483648', 1], ['-4', 1], ['0', 1], ['2.5', 1], ['1e2', 1], ['', 1]]) {
    assert.equal(normaliseQuantity(input), expected)
  }
})

test('overlapping mutations cannot acquire the same view', () => {
  const gate = createMutationGate()
  const first = gate.acquire()
  assert.ok(first)
  assert.equal(gate.acquire(), null)
  assert.equal(gate.release(first), true)
  assert.ok(gate.acquire())
})

test('navigation invalidates old results without releasing a newer operation', () => {
  const gate = createMutationGate()
  const first = gate.acquire()
  gate.invalidate()
  const second = gate.acquire()
  assert.equal(gate.isCurrent(first), false)
  assert.equal(gate.release(first), false)
  assert.equal(gate.isCurrent(second), true)
  assert.equal(gate.release(second), true)
})


test('navigation preserves outstanding network operations', () => {
  const gate = createMutationGate()

  assert.equal(gate.hasOutstanding(), false)

  const first = gate.acquire()

  assert.ok(first)
  assert.equal(gate.hasOutstanding(), true)

  gate.invalidate()

  assert.equal(gate.isBusy(), false)
  assert.equal(gate.isCurrent(first), false)
  assert.equal(gate.hasOutstanding(), true)

  assert.equal(gate.release(first), false)
  assert.equal(gate.hasOutstanding(), false)
})

test('all outstanding operations must finish before notification submission', () => {
  const gate = createMutationGate()

  const first = gate.acquire()
  gate.invalidate()

  const second = gate.acquire()
  gate.invalidate()

  const third = gate.acquire()

  assert.equal(gate.hasOutstanding(), true)

  assert.equal(gate.release(second), false)
  assert.equal(gate.hasOutstanding(), true)
  assert.equal(gate.isCurrent(third), true)

  assert.equal(gate.release(third), true)
  assert.equal(gate.isBusy(), false)
  assert.equal(gate.hasOutstanding(), true)

  assert.equal(gate.release(first), false)
  assert.equal(gate.hasOutstanding(), false)
})

test('releasing an obsolete ticket cannot affect a current operation', () => {
  const gate = createMutationGate()

  const first = gate.acquire()

  assert.equal(gate.release(first), true)

  const second = gate.acquire()

  assert.equal(gate.release(first), false)
  assert.equal(gate.hasOutstanding(), true)
  assert.equal(gate.isCurrent(second), true)

  assert.equal(gate.release(second), true)
  assert.equal(gate.hasOutstanding(), false)
})
