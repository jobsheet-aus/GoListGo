import { test } from 'node:test'
import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import ts from 'typescript'

// Use the project's installed TypeScript compiler, without a test dependency.
const source = readFileSync(new URL('../src/accessReconciliation.ts', import.meta.url), 'utf8')
const { outputText } = ts.transpileModule(source, {
  compilerOptions: { module: ts.ModuleKind.ESNext, target: ts.ScriptTarget.ES2022 },
})
const { isCurrentRequest, isWithdrawnSnapshot } = await import('data:text/javascript,' + encodeURIComponent(outputText))

test('current request is accepted', () => {
  assert.equal(isCurrentRequest('a', 1, 2, 'a', 1, 2), true)
})
test('older discovery or snapshot response is rejected', () => {
  assert.equal(isCurrentRequest('a', 1, 2, 'a', 1, 3), false)
})
test('sign-out, account switch and same-account reauthentication invalidate responses', () => {
  assert.equal(isCurrentRequest('a', 1, 2, null, 2, 2), false)
  assert.equal(isCurrentRequest('a', 1, 2, 'b', 2, 2), false)
  assert.equal(isCurrentRequest('a', 1, 2, 'a', 3, 2), false)
})
test('only explicit inactive states confirm withdrawal', () => {
  for (const state of ['removed', 'deleted', 'not_found']) assert.equal(isWithdrawnSnapshot(state), true)
  for (const state of ['active', '', 'error', 'timeout']) assert.equal(isWithdrawnSnapshot(state), false)
})
