import { test } from 'node:test'
import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import ts from 'typescript'

const source = readFileSync(
  new URL('../src/sharing/listNotificationLink.ts', import.meta.url),
  'utf8',
)

const { outputText } = ts.transpileModule(source, {
  compilerOptions: {
    module: ts.ModuleKind.ESNext,
    target: ts.ScriptTarget.ES2022,
  },
})

const { readListNotificationLink } = await import(
  'data:text/javascript,' + encodeURIComponent(outputText)
)

const id = '12345678-1234-1234-1234-123456789abc'

test('direct list notification links recognise valid list identities', () => {
  assert.deepEqual(
    readListNotificationLink('/list', `?id=${id}`),
    { id },
  )

  assert.deepEqual(
    readListNotificationLink('/list/', `?id=${id.toUpperCase()}`),
    { id },
  )
})

test('notification links remain independent of invitation routes', () => {
  for (const path of ['/', '/invite', '/lists', '/list/other']) {
    assert.equal(
      readListNotificationLink(path, `?id=${id}`),
      null,
    )
  }
})

test('missing, invalid and ambiguous list identities are rejected', () => {
  for (const search of [
    '',
    '?id=',
    '?id=invalid',
    '?token=legacy',
    `?id=${id}&id=${id}`,
    `?id=${id}&id=invalid`,
    `?id=${id}%20`,
  ]) {
    assert.deepEqual(
      readListNotificationLink('/list', search),
      { id: null },
    )
  }
})

test('notification links tolerate unrelated query parameters', () => {
  assert.deepEqual(
    readListNotificationLink(
      '/list',
      `?source=notification&id=${id}`,
    ),
    { id },
  )
})
