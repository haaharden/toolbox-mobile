// Synchronously apply cached theme & typography before CSS paints to prevent white flash.
;(() => {
  'use strict'
  try {
    const root = document.documentElement
    const mode = localStorage.getItem('toolbox.theme') || 'system'
    const dark = mode === 'dark' || (mode !== 'light' && matchMedia('(prefers-color-scheme:dark)').matches)
    root.dataset.theme = dark ? 'dark' : 'light'
    const raw = localStorage.getItem('toolbox.typo')
    if (raw) {
      const t = JSON.parse(raw)
      if ([15, 17, 19, 21].includes(t.size)) root.style.setProperty('--body-size', t.size + 'px')
      if (t.serif) root.style.setProperty('--body-font', 'var(--serif)')
      if (t.measure) {
        root.dataset.measure = t.measure
        root.style.setProperty('--measure', t.measure === 'full' ? '100%' : t.measure === 'wide' ? '940px' : '720px')
      }
      if (t.loose) root.style.setProperty('--leading', '2.1')
    }
  } catch { /* ignore storage restrictions */ }
})()
