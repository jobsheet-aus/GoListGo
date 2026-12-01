import { test } from 'node:test'
import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import ts from 'typescript'

const source = readFileSync(new URL('../src/sharing/invitationLink.ts', import.meta.url), 'utf8')
const { outputText } = ts.transpileModule(source, {
  compilerOptions: { module: ts.ModuleKind.ESNext, target: ts.ScriptTarget.ES2022 },
})
const { readInvitationLink } = await import('data:text/javascript,' + encodeURIComponent(outputText))
const id = '12345678-1234-1234-1234-123456789abc'

test('only the invitation route recognises a link identifier', () => {
  assert.equal(readInvitationLink('/', `?id=${id}`), null)
  assert.deepEqual(readInvitationLink('/invite/', `?id=${id.toUpperCase()}&email=someone@example.com`), { id })
})

test('invalid, missing and ambiguous invitation identifiers are unavailable', () => {
  for (const search of ['', '?token=legacy', '?id=invalid', `?id=${id}&id=${id}`]) {
    assert.deepEqual(readInvitationLink('/invite', search), { id: null })
  }
})
