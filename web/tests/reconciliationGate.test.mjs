import { test } from 'node:test'
import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import ts from 'typescript'

const source = readFileSync(new URL('../src/sharing/reconciliationGate.ts', import.meta.url), 'utf8')
const { outputText } = ts.transpileModule(source, {
  compilerOptions: { module: ts.ModuleKind.ESNext, target: ts.ScriptTarget.ES2022 },
})
const { createReconciliationGate } = await import('data:text/javascript,' + encodeURIComponent(outputText))

function activeGate() {
  const gate = createReconciliationGate()
  gate.activate()
  return gate
}

test('new discovery and writes invalidate earlier reads; overlapping writes are rejected', () => {
  const gate = activeGate()
  const first = gate.beginRead()
  const second = gate.beginRead()
  assert.equal(gate.isReadCurrent(first), false)
  assert.equal(gate.isReadCurrent(second), true)
  const write = gate.beginWrite()
  assert.notEqual(write, null)
  assert.equal(gate.isReadCurrent(second), false)
  assert.equal(gate.beginWrite(), null)
  assert.equal(gate.beginRead(), null)
  assert.equal(gate.release(write), true)
  assert.notEqual(gate.beginRead(), null)
})

test('signals during post-write reconciliation cause another refresh', async () => {
  const gate = activeGate()
  const write = gate.beginWrite()
  let calls = 0
  await gate.reconcileAfterWrite(write, () => true, async ticket => {
    assert.notEqual(gate.beginRead(ticket), null)
    if (++calls === 1) {
      await Promise.resolve()
      assert.equal(gate.beginRead(), null)
      assert.equal(gate.beginRead(), null)
    }
  })
  assert.equal(calls, 2)
  assert.equal(gate.release(write), true)
})

test('reset invalidates reads and writes without releasing a newer operation', async () => {
  const gate = activeGate()
  const oldRead = gate.beginRead()
  const oldWrite = gate.beginWrite()
  gate.reset()
  assert.equal(gate.beginRead(), null)
  gate.activate()
  const newWrite = gate.beginWrite()
  assert.equal(gate.isReadCurrent(oldRead), false)
  assert.equal(gate.isWriteCurrent(oldWrite), false)
  assert.equal(gate.beginRead(oldWrite), null)
  assert.equal(gate.release(oldWrite), false)
  await gate.reconcileAfterWrite(oldWrite, () => true, async () => assert.fail('obsolete refresh'))
  assert.equal(gate.isWriteCurrent(newWrite), true)
  assert.equal(gate.release(newWrite), true)
})

test('external account invalidation stops post-write reconciliation', async () => {
  const gate = activeGate()
  const write = gate.beginWrite()
  let current = true
  let calls = 0
  await gate.reconcileAfterWrite(write, () => current, async () => {
    calls++
    gate.beginRead()
    current = false
  })
  assert.equal(calls, 1)
  assert.equal(gate.release(write), true)
})
