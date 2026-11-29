export function isFocusSearchShortcut(event) {
  return (event.metaKey || event.ctrlKey)
    && typeof event.key === 'string'
    && event.key.toLowerCase() === 'k'
}

export function isSubmitSearchShortcut(event) {
  return (event.metaKey || event.ctrlKey)
    && typeof event.key === 'string'
    && event.key === 'Enter'
}
