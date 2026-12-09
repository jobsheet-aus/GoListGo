import assert from 'node:assert/strict'
import test from 'node:test'
import { readFileSync } from 'node:fs'
import ts from 'typescript'

const source = readFileSync(
  new URL('../src/lists/completionUndo.ts', import.meta.url),
  'utf8',
)

const compiled = ts.transpileModule(source, {
  compilerOptions: {
    target: ts.ScriptTarget.ES2022,
    module: ts.ModuleKind.ESNext,
  },
}).outputText

const { completionUndoFilter } = await import(
  `data:text/javascript;base64,${Buffer.from(compiled).toString('base64')}`
)

const first = '00000000-0000-4000-8000-000000000001'
const second = '00000000-0000-4000-8000-000000000002'

test('empty undo selection produces no filter', () => {
  assert.equal(completionUndoFilter([]), '')
})

test('undo matches authoritative completion revision', () => {
  assert.equal(
    completionUndoFilter([
      { id: first, completion_revision: 7 },
    ]),
    `and(id.eq.${first},completion_revision.eq.7)`,
  )
})

test('different items retain their own completion revisions', () => {
  assert.equal(
    completionUndoFilter([
      { id: first, completion_revision: 7 },
      { id: second, completion_revision: 19 },
    ]),
    [
      `and(id.eq.${first},completion_revision.eq.7)`,
      `and(id.eq.${second},completion_revision.eq.19)`,
    ].join(','),
  )
})

test('identical duplicate receipts are consolidated', () => {
  assert.equal(
    completionUndoFilter([
      { id: first, completion_revision: 7 },
      { id: first, completion_revision: 7 },
    ]),
    `and(id.eq.${first},completion_revision.eq.7)`,
  )
})

test('conflicting duplicate receipts are rejected', () => {
  assert.throws(
    () => completionUndoFilter([
      { id: first, completion_revision: 7 },
      { id: first, completion_revision: 8 },
    ]),
    /Conflicting completion revisions/,
  )
})

test('invalid item identities are rejected', () => {
  assert.throws(
    () => completionUndoFilter([
      { id: 'invalid', completion_revision: 7 },
    ]),
    /Invalid completion undo item identity/,
  )
})

test('filter syntax injection is rejected', () => {
  assert.throws(
    () => completionUndoFilter([
      {
        id: `${first}),id.neq.${second}`,
        completion_revision: 7,
      },
    ]),
    /Invalid completion undo item identity/,
  )
})

test('invalid completion revisions are rejected', () => {
  for (const revision of [
    -1,
    1.5,
    NaN,
    Infinity,
    Number.MAX_SAFE_INTEGER + 1,
    undefined,
    '7',
  ]) {
    assert.throws(
      () => completionUndoFilter([
        { id: first, completion_revision: revision },
      ]),
      /Invalid completion revision/,
    )
  }
})

test('initial completion revision is valid', () => {
  assert.equal(
    completionUndoFilter([
      { id: first, completion_revision: 0 },
    ]),
    `and(id.eq.${first},completion_revision.eq.0)`,
  )
})
