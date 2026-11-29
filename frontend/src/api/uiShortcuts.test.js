import assert from 'node:assert/strict'
import { test } from 'node:test'
import { isFocusSearchShortcut, isSubmitSearchShortcut } from './uiShortcuts.js'

test('recognizes Ctrl and Cmd search shortcuts', () => {
  assert.equal(isFocusSearchShortcut({ ctrlKey: true, metaKey: false, key: 'k' }), true)
  assert.equal(isFocusSearchShortcut({ ctrlKey: false, metaKey: true, key: 'K' }), true)
  assert.equal(isSubmitSearchShortcut({ ctrlKey: true, metaKey: false, key: 'Enter' }), true)
  assert.equal(isSubmitSearchShortcut({ ctrlKey: false, metaKey: true, key: 'Enter' }), true)
})

test('does not treat ordinary typing or unmodified Enter as shortcuts', () => {
  assert.equal(isFocusSearchShortcut({ ctrlKey: false, metaKey: false, key: 'k' }), false)
  assert.equal(isSubmitSearchShortcut({ ctrlKey: false, metaKey: false, key: 'Enter' }), false)
  assert.equal(isSubmitSearchShortcut({ ctrlKey: false, metaKey: false, key: 'e' }), false)
})
