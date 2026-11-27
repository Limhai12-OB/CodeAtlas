// Applies the persisted theme before first paint (dark is the default).
// Kept as an external file so the Content-Security-Policy needs no inline-script exception.
try {
  var t = JSON.parse(localStorage.getItem('codeatlas.theme') || '{}').state
  if (t && t.theme === 'light') document.documentElement.classList.remove('dark')
} catch (e) {
  /* ignore */
}
