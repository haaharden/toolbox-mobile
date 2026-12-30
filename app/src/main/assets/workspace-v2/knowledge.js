// Phase 3: Knowledge graph index (wikilinks, backlinks, unlinked mentions, tags),
// visual line-by-line diff for history, fuzzy search, and Quick Switcher / Command Palette.
;(() => {
  'use strict'

  const esc = s => String(s ?? '').replaceAll('&', '&amp;').replaceAll('<', '&lt;').replaceAll('>', '&gt;').replaceAll('"', '&quot;')

  function extractFromHtml(html) {
    const links = []
    const tags = new Set()
    const source = String(html || '')
    if (!source) return { links, tags }

    // Extract explicit <a data-note-id="...">label</a>
    const linkRe = /<a\b[^>]*\bdata-note-id="([^"]+)"[^>]*>([\s\S]*?)<\/a>/gi
    let m
    while ((m = linkRe.exec(source))) {
      const targetId = m[1]
      const label = m[2].replace(/<[^>]+>/g, '').trim()
      if (targetId) links.push({ targetId, label })
    }

    // Extract explicit <span data-tag="...">
    const tagAttrRe = /\bdata-tag="([^"]+)"/gi
    while ((m = tagAttrRe.exec(source))) {
      const t = m[1].trim()
      if (t) tags.add(t)
    }

    // Also extract plain #tags outside tags/code blocks/hex colors
    const stripped = source
      .replace(/<pre\b[\s\S]*?<\/pre>/gi, ' ')
      .replace(/<code\b[\s\S]*?<\/code>/gi, ' ')
      .replace(/<[^>]+>/g, ' ')
      .replace(/&[a-z0-9#]+;/gi, ' ')
    const inlineTagRe = /(?:^|[\s(（【\[])#([\p{L}\p{N}_/-]{1,40})(?=$|[\s.,;:!?，。；：！？)）】\]])/gu
    while ((m = inlineTagRe.exec(stripped))) {
      const t = m[1]
      if (!/^[0-9a-f]{3,8}$/i.test(t) && !/^\d+$/.test(t)) tags.add(t)
    }

    return { links, tags }
  }

  function snippetAround(plainText, term, radius = 42) {
    const text = String(plainText || '')
    if (!text) return ''
    if (!term) return text.slice(0, 96)
    const idx = text.toLowerCase().indexOf(term.toLowerCase())
    if (idx < 0) return text.slice(0, 96)
    const start = Math.max(0, idx - radius)
    const end = Math.min(text.length, idx + term.length + radius)
    return (start > 0 ? '…' : '') + text.slice(start, end) + (end < text.length ? '…' : '')
  }

  function buildIndex(state, plainFn, labelFn) {
    const liveNotes = (state?.notes || []).filter(n => !n.deleted)
    const byId = new Map(liveNotes.map(n => [n.id, n]))
    const outgoing = new Map()
    const backlinks = new Map()
    const tags = new Map()
    const noteTags = new Map()

    for (const note of liveNotes) {
      const { links, tags: foundTags } = extractFromHtml(note.html)
      const noteText = plainFn(note)
      const uniqueTargets = new Set()
      const outList = []

      for (const link of links) {
        if (link.targetId === note.id || uniqueTargets.has(link.targetId)) continue
        const target = byId.get(link.targetId)
        if (!target) continue
        uniqueTargets.add(link.targetId)
        const targetTitle = labelFn(target)
        outList.push({ note: target, title: targetTitle, snippet: snippetAround(plainFn(target), '', 44) })
        if (!backlinks.has(target.id)) backlinks.set(target.id, [])
        backlinks.get(target.id).push({
          note,
          title: labelFn(note),
          snippet: snippetAround(noteText, link.label || targetTitle, 38),
        })
      }

      outgoing.set(note.id, outList)
      const tagList = [...foundTags].sort((a, b) => a.localeCompare(b, 'zh-CN'))
      noteTags.set(note.id, tagList)
      for (const tag of tagList) {
        if (!tags.has(tag)) tags.set(tag, [])
        tags.get(tag).push(note)
      }
    }

    function unlinkedMentions(targetNote) {
      if (!targetNote) return []
      const title = (targetNote.title || '').trim()
      if (title.length < 2) return []
      const lower = title.toLowerCase()
      const alreadyLinked = new Set((backlinks.get(targetNote.id) || []).map(b => b.note.id))
      const hits = []
      for (const note of liveNotes) {
        if (note.id === targetNote.id || alreadyLinked.has(note.id)) continue
        const text = plainFn(note)
        if (text.toLowerCase().includes(lower)) {
          hits.push({ note, title: labelFn(note), snippet: snippetAround(text, title, 36) })
          if (hits.length >= 25) break
        }
      }
      return hits
    }

    const sortedTags = [...tags.entries()].sort((a, b) => b[1].length - a[1].length || a[0].localeCompare(b[0], 'zh-CN'))
    return { byId, outgoing, backlinks, tags, sortedTags, noteTags, unlinkedMentions }
  }

  // Fuzzy subsequence scorer with exact/prefix/word-boundary boosts
  function fuzzyScore(query, target) {
    const q = String(query || '').trim().toLowerCase()
    const t = String(target || '')
    const tl = t.toLowerCase()
    if (!q) return { score: 1, positions: [] }
    const direct = tl.indexOf(q)
    if (direct >= 0) {
      const positions = Array.from({ length: q.length }, (_, i) => direct + i)
      const bonus = direct === 0 ? 120 : 80
      return { score: bonus + (q.length / Math.max(1, tl.length)) * 30, positions }
    }
    let qi = 0
    let score = 0
    let streak = 0
    const positions = []
    for (let i = 0; i < tl.length && qi < q.length; i++) {
      if (tl[i] === q[qi]) {
        positions.push(i)
        streak++
        score += 10 + streak * 4 + (i === 0 || /[\s/_\-.]/.test(tl[i - 1]) ? 12 : 0)
        qi++
      } else {
        streak = 0
      }
    }
    if (qi < q.length) return null
    return { score: score - (tl.length - q.length) * 0.15, positions }
  }

  function highlightFuzzy(text, positions) {
    if (!positions || !positions.length) return esc(text)
    const set = new Set(positions)
    let out = ''
    let inMark = false
    for (let i = 0; i < text.length; i++) {
      const hit = set.has(i)
      if (hit && !inMark) {
        out += '<mark>'
        inMark = true
      } else if (!hit && inMark) {
        out += '</mark>'
        inMark = false
      }
      out += esc(text[i])
    }
    if (inMark) out += '</mark>'
    return out
  }

  // LCS line-by-line visual diff for note history comparison
  function diffLines(oldText, newText) {
    const a = String(oldText || '').replace(/\r\n?/g, '\n').split('\n')
    const b = String(newText || '').replace(/\r\n?/g, '\n').split('\n')
    // Guard against huge documents: trim shared prefix/suffix first
    let start = 0
    while (start < a.length && start < b.length && a[start] === b[start]) start++
    let endA = a.length - 1
    let endB = b.length - 1
    while (endA >= start && endB >= start && a[endA] === b[endB]) {
      endA--
      endB--
    }
    const prefix = a.slice(0, start).map(line => ({ type: 'same', text: line }))
    const suffix = a.slice(endA + 1).map(line => ({ type: 'same', text: line }))
    const midA = a.slice(start, endA + 1)
    const midB = b.slice(start, endB + 1)

    if (midA.length * midB.length > 90000) {
      return [
        ...prefix,
        ...midA.map(line => ({ type: 'del', text: line })),
        ...midB.map(line => ({ type: 'add', text: line })),
        ...suffix,
      ]
    }

    const m = midA.length
    const n = midB.length
    const dp = Array.from({ length: m + 1 }, () => new Uint16Array(n + 1))
    for (let i = m - 1; i >= 0; i--) {
      for (let j = n - 1; j >= 0; j--) {
        dp[i][j] = midA[i] === midB[j] ? dp[i + 1][j + 1] + 1 : Math.max(dp[i + 1][j], dp[i][j + 1])
      }
    }
    const mid = []
    let i = 0
    let j = 0
    while (i < m && j < n) {
      if (midA[i] === midB[j]) {
        mid.push({ type: 'same', text: midA[i] })
        i++
        j++
      } else if (dp[i + 1][j] >= dp[i][j + 1]) {
        mid.push({ type: 'del', text: midA[i++] })
      } else {
        mid.push({ type: 'add', text: midB[j++] })
      }
    }
    while (i < m) mid.push({ type: 'del', text: midA[i++] })
    while (j < n) mid.push({ type: 'add', text: midB[j++] })
    return [...prefix, ...mid, ...suffix]
  }

  function renderDiffHtml(oldHtml, newHtml, htmlToLines) {
    const oldLines = htmlToLines(oldHtml)
    const newLines = htmlToLines(newHtml)
    const rows = diffLines(oldLines, newLines)
    let added = 0
    let removed = 0
    const rendered = rows
      .map(r => {
        if (r.type === 'add') added++
        if (r.type === 'del') removed++
        const sign = r.type === 'add' ? '+' : r.type === 'del' ? '−' : ' '
        return '<div class="diff-line diff-' + r.type + '"><span class="diff-sign">' + sign + '</span><span>' + (esc(r.text) || '&nbsp;') + '</span></div>'
      })
      .join('')
    return { added, removed, html: '<div class="diff-view">' + rendered + '</div>' }
  }

  // Centered Obsidian-style Quick Switcher (Ctrl+P/O) & Command Palette (Ctrl+Shift+P or `>` prefix)
  function createPalette(ctx) {
    const backdrop = document.createElement('div')
    backdrop.id = 'palette-shade'
    backdrop.className = 'palette-shade'
    backdrop.hidden = true

    const box = document.createElement('div')
    box.id = 'palette'
    box.className = 'palette'
    box.setAttribute('role', 'dialog')
    box.setAttribute('aria-modal', 'true')
    box.setAttribute('aria-label', '快速切换与命令面板')
    box.hidden = true
    box.innerHTML =
      '<div class="palette-head">' +
        '<span class="palette-badge" id="palette-badge">笔记</span>' +
        '<input id="palette-input" type="search" autocomplete="off" spellcheck="false" placeholder="搜索笔记、路径、#标签，或输入 > 执行命令…">' +
        '<kbd>Esc</kbd>' +
      '</div>' +
      '<div id="palette-list" class="palette-list" role="listbox"></div>' +
      '<div class="palette-foot">' +
        '<span><kbd>Enter</kbd> 打开</span>' +
        '<span><kbd>Ctrl+Enter</kbd> 向右分屏</span>' +
        '<span><kbd>Alt+Enter</kbd> 新标签</span>' +
        '<span><kbd>&gt;</kbd> 命令模式</span>' +
      '</div>'

    document.body.append(backdrop, box)

    const input = box.querySelector('#palette-input')
    const badge = box.querySelector('#palette-badge')
    const list = box.querySelector('#palette-list')
    let entries = []
    let activeIndex = 0
    let opener = null

    function isOpen() {
      return !box.hidden
    }

    function close(returnFocus = true) {
      if (box.hidden) return false
      box.hidden = true
      backdrop.hidden = true
      entries = []
      if (returnFocus && opener && opener.isConnected) opener.focus({ preventScroll: true })
      opener = null
      return true
    }

    function buildEntries(raw) {
      const trimmed = raw.trim()
      const isCmd = trimmed.startsWith('>')
      badge.textContent = isCmd ? '命令' : '笔记'
      badge.classList.toggle('cmd', isCmd)

      if (isCmd) {
        const q = trimmed.slice(1).trim()
        const cmds = ctx.getCommands()
        const scored = []
        for (const cmd of cmds) {
          const hit = fuzzyScore(q, cmd.title + ' ' + (cmd.keywords || ''))
          if (!hit) continue
          const titleHit = fuzzyScore(q, cmd.title)
          scored.push({
            kind: 'cmd',
            score: (titleHit ? titleHit.score + 40 : hit.score),
            cmd,
            titleHtml: titleHit ? highlightFuzzy(cmd.title, titleHit.positions) : esc(cmd.title),
          })
        }
        return scored.sort((a, b) => b.score - a.score).slice(0, 18)
      }

      const notes = ctx.getNotes()
      const recentIds = ctx.getRecentIds()
      const tagFilter = trimmed.startsWith('#') ? trimmed.slice(1).toLowerCase() : ''
      const scored = []
      for (const item of notes) {
        if (tagFilter) {
          const matchedTag = (item.tags || []).find(t => t.toLowerCase().includes(tagFilter))
          if (!matchedTag) continue
          scored.push({
            kind: 'note',
            score: 100 + (item.updated / 1e13),
            item,
            titleHtml: esc(item.title),
            subHtml: '<span class="pal-tag">#' + esc(matchedTag) + '</span> ' + esc(item.path || '未归档'),
          })
          continue
        }
        const titleHit = fuzzyScore(trimmed, item.title)
        const pathHit = !titleHit && trimmed ? fuzzyScore(trimmed, item.path || '') : null
        const bodyHit = !titleHit && !pathHit && trimmed && item.plain.toLowerCase().includes(trimmed.toLowerCase())
        if (trimmed && !titleHit && !pathHit && !bodyHit) continue
        const mruPos = recentIds.indexOf(item.id)
        const mruBoost = mruPos >= 0 ? Math.max(0, 45 - mruPos * 4) : 0
        const baseScore = titleHit ? titleHit.score + 60 : pathHit ? pathHit.score + 20 : bodyHit ? 15 : 10
        scored.push({
          kind: 'note',
          score: baseScore + mruBoost + (item.updated / 1e14),
          item,
          titleHtml: titleHit ? highlightFuzzy(item.title, titleHit.positions) : esc(item.title),
          subHtml: esc(item.path || '未归档') + (bodyHit ? ' · ' + esc(snippetAround(item.plain, trimmed, 22)) : ''),
        })
      }
      scored.sort((a, b) => b.score - a.score)
      const out = scored.slice(0, 16)
      if (trimmed && !trimmed.startsWith('#') && !notes.some(n => n.title.toLowerCase() === trimmed.toLowerCase())) {
        out.push({
          kind: 'create',
          title: trimmed,
          titleHtml: '＋ 新建笔记「' + esc(trimmed) + '」',
          subHtml: '在当前目录创建并立即打开',
        })
      }
      return out
    }

    function render() {
      entries = buildEntries(input.value)
      activeIndex = Math.min(activeIndex, Math.max(0, entries.length - 1))
      if (!entries.length) {
        list.innerHTML = '<div class="palette-empty">没有匹配项</div>'
        return
      }
      list.innerHTML = entries
        .map((e, i) => {
          const kbd = e.kind === 'cmd' && e.cmd.shortcut ? '<kbd>' + esc(e.cmd.shortcut) + '</kbd>' : ''
          const sub = e.kind === 'cmd' ? (e.cmd.group ? '<small>' + esc(e.cmd.group) + '</small>' : '') : '<small>' + e.subHtml + '</small>'
          return (
            '<button type="button" role="option" class="palette-row' +
            (i === activeIndex ? ' active' : '') +
            '" data-pidx="' + i + '" aria-selected="' + (i === activeIndex) + '">' +
            '<span class="palette-main"><strong>' + e.titleHtml + '</strong>' + sub + '</span>' +
            kbd +
            '</button>'
          )
        })
        .join('')
      list.querySelector('.active')?.scrollIntoView({ block: 'nearest' })
    }

    function runEntry(idx, opts = {}) {
      const entry = entries[idx]
      if (!entry) return
      close(false)
      if (entry.kind === 'cmd') entry.cmd.run()
      else if (entry.kind === 'create') ctx.onCreateNote(entry.title, opts)
      else ctx.onOpenNote(entry.item.id, opts)
    }

    function open(initialValue = '') {
      opener = document.activeElement instanceof HTMLElement ? document.activeElement : null
      backdrop.hidden = false
      box.hidden = false
      input.value = initialValue
      activeIndex = 0
      render()
      input.focus()
      input.setSelectionRange(input.value.length, input.value.length)
    }

    input.addEventListener('input', () => {
      activeIndex = 0
      render()
    })

    input.addEventListener('keydown', e => {
      if (e.isComposing) return
      if (e.key === 'Escape') {
        e.preventDefault()
        e.stopPropagation()
        close(true)
      } else if (e.key === 'ArrowDown') {
        e.preventDefault()
        if (entries.length) {
          activeIndex = (activeIndex + 1) % entries.length
          render()
        }
      } else if (e.key === 'ArrowUp') {
        e.preventDefault()
        if (entries.length) {
          activeIndex = (activeIndex - 1 + entries.length) % entries.length
          render()
        }
      } else if (e.key === 'Enter') {
        e.preventDefault()
        runEntry(activeIndex, { split: e.ctrlKey || e.metaKey, newTab: e.altKey })
      }
    })

    list.addEventListener('click', e => {
      const row = e.target.closest('[data-pidx]')
      if (!row) return
      runEntry(Number(row.dataset.pidx), { split: e.ctrlKey || e.metaKey, newTab: e.altKey })
    })

    list.addEventListener('mousemove', e => {
      const row = e.target.closest('[data-pidx]')
      if (!row) return
      const idx = Number(row.dataset.pidx)
      if (idx !== activeIndex) {
        activeIndex = idx
        list.querySelectorAll('.palette-row').forEach((n, j) => n.classList.toggle('active', j === idx))
      }
    })

    backdrop.addEventListener('click', () => close(true))

    return { open, close, isOpen }
  }

  globalThis.ToolboxKnowledge = Object.freeze({
    extractFromHtml,
    snippetAround,
    buildIndex,
    fuzzyScore,
    highlightFuzzy,
    diffLines,
    renderDiffHtml,
    createPalette,
  })
})()
