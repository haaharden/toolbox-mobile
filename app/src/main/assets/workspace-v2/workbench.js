// Phase 2 & 3: Obsidian-grade multi-tab recursive split-pane workbench,
// drag-to-split docking, per-tab undo preservation, same-note multi-view sync,
// collapsible Right Dock (Outline, Backlinks, Today Todos, Info & Visual Diff), and mobile touch bar.
;(() => {
  'use strict'

  let seq = 1
  const uid = prefix => prefix + '_' + (seq++) + '_' + Math.random().toString(36).slice(2, 7)

  // --- Pure recursive layout tree operations (also exported for unit tests) ---
  function makeTab(kind, extra = {}) {
    return {
      id: extra.id || uid('t'),
      kind: kind || 'empty',
      noteId: extra.noteId || null,
      pinned: Boolean(extra.pinned),
      reading: Boolean(extra.reading),
      scrollTop: Number.isFinite(extra.scrollTop) ? extra.scrollTop : 0,
      history: Array.isArray(extra.history) ? extra.history.slice(-30) : extra.noteId ? [extra.noteId] : [],
      historyIndex: Number.isInteger(extra.historyIndex) ? extra.historyIndex : extra.noteId ? 0 : -1,
    }
  }

  function makeGroup(tabs = [], activeTabId = null, id = uid('g')) {
    const list = tabs.length ? tabs : [makeTab('empty')]
    const active = list.some(t => t.id === activeTabId) ? activeTabId : list[0].id
    return { type: 'group', id, activeTabId: active, tabs: list }
  }

  function makeSplit(dir, children, sizes = null, id = uid('s')) {
    const equal = children.map(() => +(100 / children.length).toFixed(2))
    const validSizes = Array.isArray(sizes) && sizes.length === children.length && sizes.every(n => Number.isFinite(n) && n > 0)
      ? sizes
      : equal
    return { type: 'split', id, dir: dir === 'v' ? 'v' : 'h', sizes: validSizes, children }
  }

  function allGroups(node, out = []) {
    if (!node) return out
    if (node.type === 'group') out.push(node)
    else if (node.type === 'split' && Array.isArray(node.children)) {
      for (const child of node.children) allGroups(child, out)
    }
    return out
  }

  function findGroup(node, id) {
    if (!node) return null
    if (node.type === 'group') return node.id === id ? node : null
    if (node.type === 'split') {
      for (const child of node.children) {
        const hit = findGroup(child, id)
        if (hit) return hit
      }
    }
    return null
  }

  function normalizeTree(node) {
    if (!node) return makeGroup()
    if (node.type === 'group') {
      if (!node.tabs.length) return null
      if (!node.tabs.some(t => t.id === node.activeTabId)) node.activeTabId = node.tabs[0].id
      return node
    }
    if (node.type === 'split') {
      const nextChildren = []
      const nextSizes = []
      node.children.forEach((child, idx) => {
        const norm = normalizeTree(child)
        if (!norm) return
        // Flatten nested same-direction splits
        if (norm.type === 'split' && norm.dir === node.dir) {
          const share = (node.sizes[idx] || 100 / node.children.length) / 100
          norm.children.forEach((gc, gi) => {
            nextChildren.push(gc)
            nextSizes.push((norm.sizes[gi] || 100 / norm.children.length) * share)
          })
        } else {
          nextChildren.push(norm)
          nextSizes.push(node.sizes[idx] || 100 / node.children.length)
        }
      })
      if (!nextChildren.length) return null
      if (nextChildren.length === 1) return nextChildren[0]
      const total = nextSizes.reduce((a, b) => a + b, 0) || 100
      return makeSplit(node.dir, nextChildren, nextSizes.map(s => +((s / total) * 100).toFixed(2)), node.id)
    }
    return null
  }

  function splitGroupInTree(root, targetGroupId, side, newTab) {
    const dir = side === 'left' || side === 'right' ? 'h' : 'v'
    const before = side === 'left' || side === 'top'
    const createdGroup = makeGroup([newTab])

    function walk(node) {
      if (node.type === 'group') {
        if (node.id !== targetGroupId) return node
        return makeSplit(dir, before ? [createdGroup, node] : [node, createdGroup], [50, 50])
      }
      if (node.type === 'split') {
        const idx = node.children.findIndex(c => c.type === 'group' && c.id === targetGroupId)
        if (idx >= 0 && node.dir === dir) {
          const children = [...node.children]
          const sizes = [...node.sizes]
          const half = +(sizes[idx] / 2).toFixed(2)
          sizes[idx] = half
          const insertAt = before ? idx : idx + 1
          children.splice(insertAt, 0, createdGroup)
          sizes.splice(insertAt, 0, half)
          return makeSplit(dir, children, sizes, node.id)
        }
        return makeSplit(node.dir, node.children.map(walk), node.sizes, node.id)
      }
      return node
    }

    return { root: normalizeTree(walk(root)) || createdGroup, group: createdGroup }
  }

  function closeTabInTree(root, groupId, tabId) {
    const group = findGroup(root, groupId)
    if (!group) return { root, nextActiveGroupId: null }
    const idx = group.tabs.findIndex(t => t.id === tabId)
    if (idx < 0) return { root, nextActiveGroupId: groupId }
    group.tabs.splice(idx, 1)
    if (group.tabs.length) {
      if (group.activeTabId === tabId) {
        group.activeTabId = group.tabs[Math.min(idx, group.tabs.length - 1)].id
      }
      return { root, nextActiveGroupId: groupId }
    }
    const groups = allGroups(root)
    if (groups.length <= 1) {
      const fresh = makeTab('empty')
      group.tabs.push(fresh)
      group.activeTabId = fresh.id
      return { root, nextActiveGroupId: group.id }
    }
    const nextRoot = normalizeTree(root) || makeGroup()
    const remaining = allGroups(nextRoot)
    return { root: nextRoot, nextActiveGroupId: remaining[0]?.id || null }
  }

  function sanitizeLayout(raw, validNoteIds, fallbackNoteId = null) {
    const seenTabIds = new Set()
    const seenGroupIds = new Set()
    function cleanNode(node) {
      if (!node || typeof node !== 'object') return null
      if (node.type === 'group' && Array.isArray(node.tabs)) {
        const tabs = []
        for (const t of node.tabs) {
          if (!t || typeof t !== 'object') continue
          const id = typeof t.id === 'string' && !seenTabIds.has(t.id) ? t.id : uid('t')
          seenTabIds.add(id)
          if (t.kind === 'todos') {
            tabs.push(makeTab('todos', { id, pinned: t.pinned }))
          } else if (t.kind === 'note' && typeof t.noteId === 'string' && validNoteIds.has(t.noteId)) {
            tabs.push(makeTab('note', {
              id,
              noteId: t.noteId,
              pinned: t.pinned,
              reading: t.reading,
              scrollTop: t.scrollTop,
              history: Array.isArray(t.history) ? t.history.filter(x => validNoteIds.has(x)) : [t.noteId],
              historyIndex: t.historyIndex,
            }))
          }
        }
        if (!tabs.length) return null
        const gid = typeof node.id === 'string' && !seenGroupIds.has(node.id) ? node.id : uid('g')
        seenGroupIds.add(gid)
        return makeGroup(tabs, node.activeTabId, gid)
      }
      if (node.type === 'split' && Array.isArray(node.children)) {
        const kids = node.children.map(cleanNode).filter(Boolean)
        if (!kids.length) return null
        if (kids.length === 1) return kids[0]
        return makeSplit(node.dir, kids, node.sizes)
      }
      return null
    }
    const cleaned = normalizeTree(cleanNode(raw))
    if (cleaned) return cleaned
    return makeGroup([fallbackNoteId ? makeTab('note', { noteId: fallbackNoteId }) : makeTab('empty')])
  }

  // --- Interactive Workbench Mount ---
  function createWorkbench(ctx) {
    const {
      $, state, esc, icon, btn, choice, date, label, plain, path, mobile,
      getNote, isBlank, inTrash, getRestoreLabel,
      onRevise, onFocusNote, onDiscardDraft, onNewNote, onOpenPalette,
      onCreateTodoFromText, onToggleTodo, onQuickAddTodo, getTodayTodos,
      onReadLink, onFilterTag, onHistoryRestore, onOpenAttachment,
      onLayoutChanged, onFindBarChange, getShowToolbar, getKnowledge,
      isFrozen,
    } = ctx

    const canvas = $('wb-canvas')
    const rightDock = $('right-dock')
    const rightGrip = $('right-grip')
    const rightBody = $('rd-body')
    const tabMenu = $('tab-menu')
    const mobileBar = $('mobile-format-bar')

    let layout = makeGroup()
    let activeGroupId = layout.id
    let dockState = { open: false, width: 272, tab: 'outline' }
    let recentIds = []
    let tabDrag = null
    let menuTarget = null
    let renderedTreeSig = ''

    // Per-group mounted DOM & editor controller
    const panes = new Map()
    // Per-tab ProseMirror EditorState cache (preserves full undo/redo stack across tab switches!)
    const tabStates = new Map()

    function prefs() {
      return state().prefs
    }

    function syncPrefs() {
      const p = prefs()
      if (!p) return
      p.workbench = {
        layout,
        activeGroupId,
        dock: dockState,
        recent: recentIds.slice(0, 30),
      }
    }

    function persistLayout() {
      syncPrefs()
      onLayoutChanged()
    }

    function activeGroup() {
      return findGroup(layout, activeGroupId) || allGroups(layout)[0]
    }

    function activeTab(group = activeGroup()) {
      if (!group) return null
      return group.tabs.find(t => t.id === group.activeTabId) || group.tabs[0] || null
    }

    function activePane() {
      const g = activeGroup()
      return g ? panes.get(g.id) || null : null
    }

    function activeEditor() {
      return activePane()?.editor || null
    }

    function activeNoteId() {
      const t = activeTab()
      return t?.kind === 'note' ? t.noteId : null
    }

    function pushRecent(noteId) {
      if (!noteId) return
      recentIds = [noteId, ...recentIds.filter(id => id !== noteId)].slice(0, 30)
    }

    const MAX_TAB_STATES = 16
    function saveTabState(tabId, editorState) {
      if (tabStates.has(tabId)) tabStates.delete(tabId)
      tabStates.set(tabId, editorState)
      while (tabStates.size > MAX_TAB_STATES) {
        const oldest = tabStates.keys().next().value
        if (oldest === undefined) break
        tabStates.delete(oldest)
      }
    }

    function captureActiveTabState(groupId) {
      const pane = panes.get(groupId)
      if (!pane || !pane.tabId) return
      const group = findGroup(layout, groupId)
      const tab = group?.tabs.find(t => t.id === pane.tabId)
      if (tab && pane.paperEl) tab.scrollTop = pane.paperEl.scrollTop
      if (pane.editor && tab?.kind === 'note' && !isBlank(tab.noteId)) {
        try {
          saveTabState(tab.id, pane.editor.getState())
        } catch {
          // Ignore destroyed editor
        }
      }
    }

    function flushActive() {
      for (const pane of panes.values()) pane.editor?.flush?.()
    }

    function captureAll() {
      for (const gid of panes.keys()) captureActiveTabState(gid)
    }

    function setFocusGroup(groupId, emitFocus = true) {
      const group = findGroup(layout, groupId)
      if (!group) return
      const changed = activeGroupId !== group.id
      activeGroupId = group.id
      syncSingletonIds()
      const tab = activeTab(group)
      if (emitFocus && tab?.kind === 'note' && tab.noteId) {
        pushRecent(tab.noteId)
        onFocusNote(tab.noteId)
      }
      renderDock()
      syncMobileBar()
      if (changed) persistLayout()
    }

    function syncSingletonIds() {
      // Only the focused pane holds legacy singleton IDs (#desk, #trail, #find-bar, #find-text,
      // #find-count, #paper, #page, #title, #metadata) so all tests and shortcuts target the focused pane.
      for (const [gid, pane] of panes.entries()) {
        const focused = gid === activeGroupId
        pane.rootEl.classList.toggle('focused', focused)
        const map = [
          [pane.rootEl, 'desk'],
          [pane.trailEl, 'trail'],
          [pane.findEl, 'find-bar'],
          [pane.findInput, 'find-text'],
          [pane.findCount, 'find-count'],
          [pane.paperEl, 'paper'],
          [pane.pageEl, 'page'],
          [pane.titleEl, 'title'],
          [pane.metaEl, 'metadata'],
        ]
        for (const [el, id] of map) {
          if (!el) continue
          if (focused) el.id = id
          else if (el.id === id) el.removeAttribute('id')
        }
      }
    }

    function treeStructureSignature(node) {
      if (!node) return ''
      if (node.type === 'group') return 'G:' + node.id
      return 'S:' + node.id + ':' + node.dir + '[' + node.children.map(treeStructureSignature).join(',') + ']'
    }

    function closeTabMenu() {
      if (!tabMenu.hidden) {
        tabMenu.hidden = true
        menuTarget = null
      }
    }

    function openTabMenu(groupId, tabId, x, y) {
      const group = findGroup(layout, groupId)
      const tab = group?.tabs.find(t => t.id === tabId)
      if (!group || !tab) return
      menuTarget = { groupId, tabId }
      const isNote = tab.kind === 'note' && tab.noteId
      tabMenu.innerHTML =
        (isNote
          ? '<button type="button" data-tact="splitH">向右分屏</button>' +
            '<button type="button" data-tact="splitV">向下分屏</button>' +
            '<button type="button" data-tact="duplicateRight">在右侧双开此笔记</button><hr>'
          : '') +
        '<button type="button" data-tact="pin">' + (tab.pinned ? '取消固定标签' : '固定标签') + '</button>' +
        (isNote ? '<button type="button" data-tact="locate">在目录中定位</button>' : '') +
        '<hr>' +
        '<button type="button" data-tact="closeOthers">关闭其他标签</button>' +
        '<button type="button" data-tact="closeRight">关闭右侧标签</button>' +
        (tab.pinned ? '' : '<button type="button" data-tact="close" class="danger">关闭标签</button>')
      tabMenu.hidden = false
      tabMenu.style.left = Math.max(8, Math.min(x, innerWidth - tabMenu.offsetWidth - 8)) + 'px'
      tabMenu.style.top = Math.max(8, Math.min(y, innerHeight - tabMenu.offsetHeight - 8)) + 'px'
    }

    function tabTitle(tab) {
      if (tab.kind === 'todos') return '今日待办'
      if (tab.kind === 'empty') return '新标签页'
      const n = getNote(tab.noteId)
      return n ? label(n) : '未命名笔记'
    }

    function renderTabbar(group, pane) {
      const strip = pane.tabStripEl
      strip.innerHTML = group.tabs
        .map(tab => {
          const isActive = tab.id === group.activeTabId
          const ico = tab.kind === 'todos' ? 'checked' : tab.kind === 'empty' ? 'plus' : 'file'
          const title = tabTitle(tab)
          return (
            '<div class="wb-tab' + (isActive ? ' active' : '') + '" role="tab" draggable="true" ' +
            'data-gid="' + group.id + '" data-tid="' + tab.id + '" aria-selected="' + isActive + '" title="' + esc(title) + '">' +
            '<span class="wb-tab-ico">' + icon(ico, 14) + '</span>' +
            '<span class="wb-tab-title">' + esc(title) + '</span>' +
            (tab.pinned ? '<span class="wb-tab-pin" title="已固定">•</span>' : '<button type="button" class="wb-tab-close" data-close-tab="1" aria-label="关闭标签">×</button>') +
            '</div>'
          )
        })
        .join('')
      strip.querySelector('.wb-tab.active')?.scrollIntoView({ block: 'nearest', inline: 'nearest' })
    }

    function renderTrail(group, tab, pane) {
      const n = tab.kind === 'note' ? getNote(tab.noteId) : null
      const blank = n && isBlank(n.id)
      const groups = allGroups(layout)
      const groupsCount = groups.length
      const isFirstPane = groups[0]?.id === group.id
      const canBack = tab.kind === 'note' && tab.historyIndex > 0
      const canFwd = tab.kind === 'note' && tab.history && tab.historyIndex < tab.history.length - 1
      const trail = pane.trailEl
      trail.innerHTML =
        (isFirstPane || mobile.matches ? btn('rail', '笔记目录', mobile.matches ? 'back' : 'panel') : '') +
        (tab.kind === 'note'
          ? '<button type="button" class="wb-nav-btn" data-wb="back" data-gid="' + group.id + '" aria-label="后退" title="后退 (Alt+←)" ' + (canBack ? '' : 'disabled') + '>' + icon('back', 15) + '</button>' +
            '<button type="button" class="wb-nav-btn" data-wb="fwd" data-gid="' + group.id + '" aria-label="前进" title="前进 (Alt+→)" ' + (canFwd ? '' : 'disabled') + '>' + icon('next', 15) + '</button>'
          : '') +
        '<button class="crumb" data-act="locate">' +
          icon(tab.kind === 'todos' ? 'checked' : 'folder', 15) +
          '<span>' + esc(tab.kind === 'todos' ? '今日待办' : n?.deleted ? '回收站' : n ? path(n.folder) || '笔记' : '工作台') + '</span>' +
        '</button>' +
        '<span class="fill"></span>' +
        '<span class="local-label" ' + (n?.local ? '' : 'hidden') + '>仅本机</span>' +
        (n && !n.deleted
          ? '<button data-act="read" aria-label="阅读模式" title="切换阅读/编辑">' + icon(tab.reading ? 'write' : 'book', 15) + '<span class="wb-read-lbl">' + (tab.reading ? '编辑' : '阅读') + '</span></button>' +
            btn('outline', '右侧大纲与反链', 'outline') +
            btn('type', '阅读与排版', 'type') +
            btn('more', '笔记操作', 'more')
          : '') +
        (blank ? btn('discardDraft', '关闭空白草稿', 'close') : '') +
        (n?.deleted ? btn('undelete', getRestoreLabel(n), 'back') : '') +
        (!mobile.matches && n && !n.deleted
          ? '<button type="button" data-wb="splitRight" data-gid="' + group.id + '" title="向右分屏" aria-label="向右分屏">' + icon('panel', 15) + '</button>'
          : '') +
        (!mobile.matches && groupsCount > 1
          ? '<button type="button" data-wb="closePane" data-gid="' + group.id + '" title="关闭此分屏" aria-label="关闭此分屏">' + icon('close', 14) + '</button>'
          : '') +
        (mobile.matches ? btn('new', '新建笔记', 'write') : '')
      if (blank) {
        const moreBtn = trail.querySelector('[data-act=more]')
        if (moreBtn) moreBtn.hidden = true
      }
    }

    function fitTitle(el) {
      if (!el || !el.offsetWidth) return
      el.style.height = 'auto'
      el.style.height = el.scrollHeight + 'px'
    }

    function renderMetaTags(metaEl, n, fastWordCount = null) {
      if (!metaEl || !n) return
      const words = typeof fastWordCount === 'number' ? fastWordCount : plain(n).replace(/\s/g, '').length
      // Parse tags for ONLY this note in O(1) — never rebuild the full library knowledge graph on every edit!
      const found = globalThis.ToolboxKnowledge?.extractFromHtml(n.html)?.tags
      const tags = found ? [...found].sort((a, b) => a.localeCompare(b, 'zh-CN')) : []
      const tagsHtml = tags.length
        ? '<span class="wb-meta-tags">' + tags.map(t => '<button type="button" class="wb-meta-tag" data-tag-jump="' + esc(t) + '">#' + esc(t) + '</button>').join('') + '</span>'
        : ''
      metaEl.innerHTML = '<span class="wb-meta-count">' + esc(date(n.updated)) + '　·　' + words + ' 字</span>' + tagsHtml
    }

    function renderDockedTodosInto(container) {
      const { active, overdue } = getTodayTodos()
      const rows = active.flatMap(g => g.items.map(it => ({ ...it.row, groupLabel: g.relative || g.date })))
      container.innerHTML =
        '<div class="wb-dock-todos">' +
          '<form class="wb-dock-todo-form" data-dock-todo-form="1">' +
            '<input type="text" placeholder="快速添加今日待办，Enter 确认…" aria-label="快速添加今日待办" autocomplete="off">' +
            '<button type="submit">添加</button>' +
          '</form>' +
          (overdue.length ? '<div class="quiet" style="color:var(--accent)">' + overdue.length + ' 项已逾期</div>' : '') +
          (rows.length
            ? rows
                .map(
                  t =>
                    '<label class="wb-dock-todo-item' + (t.done ? ' done' : '') + '">' +
                    '<input type="checkbox" data-dock-todo-id="' + esc(t.id) + '"' + (t.done ? ' checked' : '') + '>' +
                    '<span>' + esc(t.text) + '</span>' +
                    (t.time ? '<span class="wb-dock-todo-meta">' + esc(t.time) + '</span>' : '') +
                    '</label>',
                )
                .join('')
            : '<p class="quiet">今日待办已全部完成</p>') +
        '</div>'
    }

    function mountPaneContent(group, pane, force = false) {
      const tab = activeTab(group)
      if (!tab) return
      const note = tab.kind === 'note' ? getNote(tab.noteId) : null
      const sameMounted =
        !force &&
        pane.tabId === tab.id &&
        pane.kind === tab.kind &&
        pane.noteId === (note?.id || null) &&
        Boolean(pane.deleted) === Boolean(note?.deleted)

      renderTabbar(group, pane)
      renderTrail(group, tab, pane)

      if (sameMounted) {
        pane.rootEl.classList.toggle('reading', Boolean(tab.reading && note && !note.deleted))
        if (pane.editor) {
          pane.editor.setEditable(!tab.reading)
          pane.editor.setShowToolbar(getShowToolbar())
          if (pane.titleEl) pane.titleEl.readOnly = Boolean(tab.reading)
        }
        if (tab.kind === 'todos') renderDockedTodosInto(pane.pageEl)
        syncSingletonIds()
        return
      }

      // Preserve outgoing tab's EditorState (undo/redo stack!) before switching
      if (pane.editor && pane.tabId && pane.tabId !== tab.id) {
        captureActiveTabState(group.id)
      }
      if (pane.editor) {
        pane.editor.destroy()
        pane.editor = null
      }

      pane.tabId = tab.id
      pane.kind = tab.kind
      pane.noteId = note?.id || null
      pane.deleted = Boolean(note?.deleted)
      pane.titleEl = null
      pane.metaEl = null
      pane.rootEl.classList.toggle('reading', Boolean(tab.reading && note && !note.deleted))

      const page = pane.pageEl
      page.innerHTML = ''
      clearTimeout(pane.metaTimer)
      if (pane.toolbarEl) {
        pane.toolbarEl.replaceChildren()
        pane.toolbarEl.hidden = true
      }

      if (tab.kind === 'todos') {
        page.innerHTML = '<h2 style="margin:0 0 14px;font-size:22px">今日待办（同屏视图）</h2><div class="wb-todos-host"></div>'
        renderDockedTodosInto(page.querySelector('.wb-todos-host'))
        syncSingletonIds()
        return
      }

      if (tab.kind === 'empty' || !note) {
        const recent = recentIds.map(id => getNote(id)).filter(n => n && !n.deleted).slice(0, 6)
        const emptyTitle = inTrash()
          ? '选择一篇笔记查看'
          : state().notes.some(x => !x.deleted)
            ? '准备开始写作'
            : '从这里开始写'
        page.innerHTML =
          '<div class="wb-start">' +
            icon('note', 38) +
            '<h2>' + esc(emptyTitle) + '</h2>' +
            '<p class="quiet">输入 <kbd>/</kbd> 插入块 · 输入 <kbd>[[</kbd> 建立双链 · 拖动笔记到边缘自由分屏</p>' +
            '<div class="wb-start-actions">' +
              '<button type="button" class="primary" data-act="new">新建笔记 (Ctrl+N)</button>' +
              '<button type="button" data-wb="palette">快速切换 (Ctrl+P)</button>' +
              '<button type="button" data-wb="openTodosTab">同屏待办</button>' +
              '<button type="button" data-act="import">导入文件</button>' +
            '</div>' +
            (recent.length
              ? '<div class="wb-start-recent"><h3>最近打开</h3>' +
                recent
                  .map(r => '<button type="button" data-wb-open="' + esc(r.id) + '" data-gid="' + group.id + '"><span>' + esc(label(r)) + '</span><small>' + esc(path(r.folder) || '未归档') + '</small></button>')
                  .join('') +
                '</div>'
              : '') +
          '</div>'
        syncSingletonIds()
        return
      }

      if (note.deleted) {
        page.innerHTML = '<h1>' + esc(label(note)) + '</h1><div>' + globalThis.ToolboxEditor.clean(note.html) + '</div>' + btn('undelete', getRestoreLabel(note), '', '', 'primary')
        syncSingletonIds()
        return
      }

      page.innerHTML = '<textarea class="wb-title" aria-label="笔记标题" placeholder="标题" rows="1"></textarea><div class="wb-meta"></div><div class="editor-host"></div><div class="wb-files"></div>'
      const titleEl = page.querySelector('.wb-title')
      const metaEl = page.querySelector('.wb-meta')
      const hostEl = page.querySelector('.editor-host')
      const filesEl = page.querySelector('.wb-files')

      pane.titleEl = titleEl
      pane.metaEl = metaEl
      titleEl.value = note.title
      titleEl.readOnly = Boolean(tab.reading)
      titleEl.onfocus = () => setFocusGroup(group.id)
      titleEl.oninput = () => {
        fitTitle(titleEl)
        onRevise(note, { title: titleEl.value }, group.id)
        syncNoteAcrossPanes(note.id, group.id)
      }
      titleEl.onkeydown = e => {
        if (e.isComposing) return
        if (e.key === 'Enter') {
          e.preventDefault()
          pane.editor?.focusStart?.()
          return
        }
        const atEnd = titleEl.selectionStart === titleEl.value.length && titleEl.selectionEnd === titleEl.value.length
        const noNewlineAfter = titleEl.selectionStart === titleEl.selectionEnd && !titleEl.value.slice(titleEl.selectionEnd).includes('\n')
        if ((e.key === 'ArrowRight' && atEnd) || (e.key === 'ArrowDown' && noNewlineAfter)) {
          e.preventDefault()
          pane.editor?.focusStart?.()
        }
      }

      const cachedState = tabStates.get(tab.id) || null
      // Only reuse cached EditorState if the note HTML matches (avoid stale state after remote sync)
      const useCached = cachedState && !isBlank(note.id) && pane.lastSyncedHtml === note.html ? cachedState : null

      pane.editor = globalThis.ToolboxEditor.mount(hostEl, {
        html: note.html,
        editable: !tab.reading,
        showToolbar: getShowToolbar(),
        toolbarContainer: pane.toolbarEl,
        useLinkPopover: true,
        initialState: useCached,
        onReadLink,
        onFocus: () => setFocusGroup(group.id),
        onFocusTitle: () => {
          if (!tab.reading && pane.titleEl) {
            pane.titleEl.focus()
            const len = pane.titleEl.value.length
            pane.titleEl.setSelectionRange(len, len)
          }
        },
        onOpenNote: (targetId, opts) => {
          const target = getNote(targetId)
          if (!target || target.deleted) return
          if (opts?.split) openNoteInSplit(group.id, 'right', targetId)
          else if (opts?.newTab) openNote(targetId, { groupId: group.id, newTab: true })
          else openNote(targetId, { groupId: group.id })
        },
        onCreateNote: title => {
          const created = onNewNote(title, '', note.folder || null, { silent: true })
          return created ? { id: created.id, title: label(created) } : null
        },
        onSearchNotes: query => {
          const q = (query || '').trim().toLowerCase()
          return state()
            .notes.filter(r => !r.deleted)
            .map(r => ({
              id: r.id,
              title: label(r),
              path: path(r.folder) || '未归档',
              preview: plain(r).slice(0, 60),
              score: !q ? r.updated : globalThis.ToolboxKnowledge.fuzzyScore(q, label(r))?.score ?? -1,
            }))
            .filter(x => x.score >= 0)
            .sort((a, b) => b.score - a.score)
        },
        onGetNotePreview: targetId => {
          const target = getNote(targetId)
          if (!target || target.deleted) return null
          return {
            title: label(target),
            path: path(target.folder) || '未归档',
            excerpt: plain(target).slice(0, 260),
            updated: date(target.updated),
          }
        },
        onClickTag: tag => onFilterTag(tag),
        onCreateTodo: text => onCreateTodoFromText(text),
        onHeadingsChange: () => {
          if (group.id === activeGroupId && dockState.open && dockState.tab === 'outline') renderDock()
        },
        onChange: html => {
          if (isFrozen() || html === note.html) return
          pane.lastSyncedHtml = html
          onRevise(note, { html }, group.id)
          const countEl = metaEl.querySelector('.wb-meta-count')
          const fastWords = pane.editor?.getWordCount?.()
          if (countEl && typeof fastWords === 'number') {
            countEl.textContent = date(note.updated) + '　·　' + fastWords + ' 字'
            clearTimeout(pane.metaTimer)
            pane.metaTimer = setTimeout(() => renderMetaTags(metaEl, note, pane.editor?.getWordCount?.()), 450)
          } else {
            renderMetaTags(metaEl, note)
          }
          syncNoteAcrossPanes(note.id, group.id)
          if (group.id === activeGroupId && dockState.open && (dockState.tab === 'backlinks' || dockState.tab === 'info')) {
            clearTimeout(pane.dockTimer)
            pane.dockTimer = setTimeout(() => renderDock(), 320)
          }
        },
      })

      pane.lastSyncedHtml = note.html
      renderMetaTags(metaEl, note, pane.editor?.getWordCount?.())
      filesEl.innerHTML = (note.attachments || []).map((f, i) => choice('attachment', f.name, 'import', i)).join('')
      fitTitle(titleEl)
      pane.paperEl.scrollTop = Number(tab.scrollTop) || 0
      syncSingletonIds()
      syncMobileBar()
    }

    // Same-note real-time dual-view sync across split panes
    function syncNoteAcrossPanes(noteId, sourceGroupId = null) {
      const note = getNote(noteId)
      if (!note) return
      const nextTitle = label(note)
      for (const group of allGroups(layout)) {
        const pane = panes.get(group.id)
        if (!pane) continue
        // Patch tab titles in place ONLY when changed (no full strip.innerHTML rebuild on every keystroke)
        for (const tab of group.tabs) {
          if (tab.kind !== 'note' || tab.noteId !== noteId) continue
          const tabEl = pane.tabStripEl.querySelector('.wb-tab[data-tid="' + tab.id + '"]')
          const titleSpan = tabEl?.querySelector('.wb-tab-title')
          if (titleSpan && titleSpan.textContent !== nextTitle) {
            titleSpan.textContent = nextTitle
            tabEl.title = nextTitle
          }
        }
        if (group.id === sourceGroupId || pane.noteId !== noteId) continue
        if (pane.titleEl && pane.titleEl.value !== note.title) {
          pane.titleEl.value = note.title
          fitTitle(pane.titleEl)
        }
        if (pane.editor && pane.lastSyncedHtml !== note.html) {
          pane.lastSyncedHtml = note.html
          pane.editor.setHTML(note.html)
        }
        renderMetaTags(pane.metaEl, note)
      }
      // Invalidate stale cached EditorStates for inactive tabs showing this note
      for (const group of allGroups(layout)) {
        for (const tab of group.tabs) {
          if (tab.kind === 'note' && tab.noteId === noteId && tab.id !== group.activeTabId) {
            tabStates.delete(tab.id)
          }
        }
      }
    }

    function createPaneDom(group) {
      const rootEl = document.createElement('section')
      rootEl.className = 'wb-pane'
      rootEl.dataset.gid = group.id

      const tabbarEl = document.createElement('div')
      tabbarEl.className = 'wb-tabbar'
      tabbarEl.innerHTML =
        '<div class="wb-tabs-strip" role="tablist"></div>' +
        '<div class="wb-tabbar-actions">' +
          '<button type="button" data-wb="newTab" data-gid="' + group.id + '" title="新建标签页" aria-label="新建标签页">' + icon('plus', 15) + '</button>' +
        '</div>'

      const trailEl = document.createElement('div')
      trailEl.className = 'wb-trail row'

      const toolbarEl = document.createElement('div')
      toolbarEl.className = 'wb-toolbar-slot'
      toolbarEl.hidden = true

      const findEl = document.createElement('div')
      findEl.className = 'wb-find row'
      findEl.hidden = true
      findEl.setAttribute('role', 'search')
      findEl.setAttribute('aria-label', '文内查找')
      findEl.innerHTML =
        '<input class="wb-find-input" aria-label="在本文中查找" placeholder="在本文中查找" autocomplete="off">' +
        '<span class="wb-find-count" role="status"></span>' +
        '<button data-act="findPrev" title="上一处 (Shift+Enter)" aria-label="上一处">' + icon('up', 16) + '</button>' +
        '<button data-act="findNext" title="下一处 (Enter)" aria-label="下一处">' + icon('down', 16) + '</button>' +
        '<button data-act="findClose" title="关闭查找 (Esc)" aria-label="关闭查找">' + icon('close', 16) + '</button>'

      const paperEl = document.createElement('div')
      paperEl.className = 'wb-paper paper'
      const pageEl = document.createElement('article')
      pageEl.className = 'wb-page'
      paperEl.append(pageEl)

      const dropOverlay = document.createElement('div')
      dropOverlay.className = 'wb-drop-overlay'
      dropOverlay.innerHTML = '<div class="wb-drop-ghost"></div>'

      rootEl.append(tabbarEl, trailEl, toolbarEl, findEl, paperEl, dropOverlay)

      const pane = {
        rootEl,
        tabbarEl,
        tabStripEl: tabbarEl.querySelector('.wb-tabs-strip'),
        trailEl,
        toolbarEl,
        findEl,
        findInput: findEl.querySelector('.wb-find-input'),
        findCount: findEl.querySelector('.wb-find-count'),
        paperEl,
        pageEl,
        dropOverlay,
        dropGhost: dropOverlay.querySelector('.wb-drop-ghost'),
        titleEl: null,
        metaEl: null,
        editor: null,
        tabId: null,
        kind: null,
        noteId: null,
        deleted: false,
        lastSyncedHtml: '',
        dockTimer: null,
        metaTimer: null,
      }

      // Focus this pane on pointerdown
      rootEl.addEventListener('pointerdown', () => {
        if (activeGroupId !== group.id) setFocusGroup(group.id)
      }, true)

      // Clicking blank canvas below editor focuses end of document immediately (Feishu / Notion / Obsidian UX)
      paperEl.addEventListener('mousedown', e => {
        if (e.button !== 0) return
        if (e.target !== paperEl && e.target !== pageEl) return
        if (pane.rootEl.classList.contains('reading') || !pane.editor) return
        const bodyRect = pane.editor.element.getBoundingClientRect()
        if (e.clientY >= bodyRect.bottom - 18) {
          e.preventDefault()
          pane.editor.focusEnd?.()
        } else if (pane.titleEl && e.clientY <= pane.titleEl.getBoundingClientRect().bottom + 8) {
          e.preventDefault()
          pane.titleEl.focus()
          const len = pane.titleEl.value.length
          pane.titleEl.setSelectionRange(len, len)
        }
      })

      // Outline scroll-spy
      let scrollSpyTimer = null
      paperEl.addEventListener('scroll', () => {
        const g = findGroup(layout, group.id)
        const t = activeTab(g)
        if (t) t.scrollTop = paperEl.scrollTop
        if (group.id === activeGroupId && dockState.open && dockState.tab === 'outline') {
          clearTimeout(scrollSpyTimer)
          scrollSpyTimer = setTimeout(() => updateOutlineSpy(), 80)
        }
      }, { passive: true })

      // Click handlers inside tab strip
      pane.tabStripEl.addEventListener('click', e => {
        const tabEl = e.target.closest('.wb-tab')
        if (!tabEl) return
        const tid = tabEl.dataset.tid
        if (e.target.closest('[data-close-tab]')) {
          e.stopPropagation()
          closeTab(group.id, tid)
          return
        }
        activateTab(group.id, tid)
      })

      pane.tabStripEl.addEventListener('auxclick', e => {
        if (e.button !== 1) return
        const tabEl = e.target.closest('.wb-tab')
        if (!tabEl) return
        e.preventDefault()
        closeTab(group.id, tabEl.dataset.tid)
      })

      pane.tabStripEl.addEventListener('contextmenu', e => {
        const tabEl = e.target.closest('.wb-tab')
        if (!tabEl) return
        e.preventDefault()
        openTabMenu(group.id, tabEl.dataset.tid, e.clientX, e.clientY)
      })

      // Tab drag start
      pane.tabStripEl.addEventListener('dragstart', e => {
        const tabEl = e.target.closest('.wb-tab')
        if (!tabEl) return
        tabDrag = { groupId: group.id, tabId: tabEl.dataset.tid }
        e.dataTransfer.setData('application/x-toolbox-tab', JSON.stringify(tabDrag))
        e.dataTransfer.effectAllowed = 'move'
      })

      pane.tabStripEl.addEventListener('dragend', () => {
        tabDrag = null
        clearDropIndicators()
      })

      // Tab reorder drop on tab strip
      pane.tabStripEl.addEventListener('dragover', e => {
        if (!isDockableDrag(e.dataTransfer)) return
        e.preventDefault()
        e.stopPropagation()
        clearTabDropClasses(pane.tabStripEl)
        const tabEl = e.target.closest('.wb-tab')
        if (tabEl) {
          const r = tabEl.getBoundingClientRect()
          tabEl.classList.add(e.clientX < r.left + r.width / 2 ? 'drag-before' : 'drag-after')
        }
      })

      pane.tabStripEl.addEventListener('drop', e => {
        if (!isDockableDrag(e.dataTransfer)) return
        e.preventDefault()
        e.stopPropagation()
        const targetTabEl = e.target.closest('.wb-tab')
        const before = targetTabEl ? e.clientX < targetTabEl.getBoundingClientRect().left + targetTabEl.getBoundingClientRect().width / 2 : false
        clearDropIndicators()
        handleDropOnGroup(group.id, 'center', e.dataTransfer, targetTabEl?.dataset.tid || null, before)
      })

      // Drag-to-split on the pane body (outer 26% edge splits left/right/top/bottom; center opens)
      let currentZone = 'center'
      rootEl.addEventListener('dragover', e => {
        if (!isDockableDrag(e.dataTransfer)) return
        if (e.target.closest('.wb-tabbar')) return
        e.preventDefault()
        const rect = rootEl.getBoundingClientRect()
        const rx = (e.clientX - rect.left) / Math.max(1, rect.width)
        const ry = (e.clientY - rect.top) / Math.max(1, rect.height)
        if (mobile.matches) {
          currentZone = 'center'
        } else if (rx < 0.25) {
          currentZone = 'left'
          pane.dropGhost.style.inset = '6px 52% 6px 6px'
          pane.dropGhost.textContent = '向左分屏'
        } else if (rx > 0.75) {
          currentZone = 'right'
          pane.dropGhost.style.inset = '6px 6px 6px 52%'
          pane.dropGhost.textContent = '向右分屏'
        } else if (ry < 0.24) {
          currentZone = 'top'
          pane.dropGhost.style.inset = '6px 6px 52% 6px'
          pane.dropGhost.textContent = '向上分屏'
        } else if (ry > 0.76) {
          currentZone = 'bottom'
          pane.dropGhost.style.inset = '52% 6px 6px 6px'
          pane.dropGhost.textContent = '向下分屏'
        } else {
          currentZone = 'center'
          pane.dropGhost.style.inset = '6px'
          pane.dropGhost.textContent = '在此窗格打开'
        }
        dropOverlay.classList.add('show')
      })

      rootEl.addEventListener('dragleave', e => {
        if (!rootEl.contains(e.relatedTarget)) dropOverlay.classList.remove('show')
      })

      rootEl.addEventListener('drop', e => {
        if (!isDockableDrag(e.dataTransfer)) return
        if (e.target.closest('.wb-tabbar')) return
        e.preventDefault()
        e.stopPropagation()
        const zone = currentZone
        clearDropIndicators()
        handleDropOnGroup(group.id, zone, e.dataTransfer)
      })

      // Inline page clicks (meta tags, empty start recent notes, docked todos)
      pageEl.addEventListener('click', e => {
        const tagBtn = e.target.closest('[data-tag-jump]')
        if (tagBtn) {
          onFilterTag(tagBtn.dataset.tagJump)
          return
        }
        const openBtn = e.target.closest('[data-wb-open]')
        if (openBtn) {
          openNote(openBtn.dataset.wbOpen, { groupId: group.id })
        }
      })

      pageEl.addEventListener('change', e => {
        const cb = e.target.closest('[data-dock-todo-id]')
        if (cb) onToggleTodo(cb.dataset.dockTodoId)
      })

      pageEl.addEventListener('submit', e => {
        const form = e.target.closest('[data-dock-todo-form]')
        if (!form) return
        e.preventDefault()
        const inp = form.querySelector('input')
        const val = inp.value.trim()
        if (!val) return
        inp.value = ''
        onQuickAddTodo(val)
      })

      panes.set(group.id, pane)
      return pane
    }

    function isDockableDrag(dt) {
      if (!dt) return false
      if (tabDrag) return true
      const types = Array.from(dt.types || [])
      return types.includes('application/x-toolbox-tab') || types.includes('application/x-toolbox-row')
    }

    function clearTabDropClasses(strip) {
      strip.querySelectorAll('.drag-before,.drag-after').forEach(el => el.classList.remove('drag-before', 'drag-after'))
    }

    function clearDropIndicators() {
      canvas.querySelectorAll('.wb-drop-overlay.show').forEach(el => el.classList.remove('show'))
      canvas.querySelectorAll('.drag-before,.drag-after').forEach(el => el.classList.remove('drag-before', 'drag-after'))
    }

    function handleDropOnGroup(targetGroupId, zone, dt, targetTabId = null, before = false) {
      let incomingTab = null
      let sourceGroupId = null
      let sourceTabId = null

      const tabPayload = dt.getData('application/x-toolbox-tab')
      const rowPayload = dt.getData('application/x-toolbox-row')

      if (tabDrag || tabPayload) {
        const info = tabDrag || JSON.parse(tabPayload)
        sourceGroupId = info.groupId
        sourceTabId = info.tabId
        const srcGroup = findGroup(layout, sourceGroupId)
        incomingTab = srcGroup?.tabs.find(t => t.id === sourceTabId) || null
      } else if (rowPayload && rowPayload.startsWith('n:')) {
        const noteId = rowPayload.slice(2)
        const note = getNote(noteId)
        if (note && !note.deleted) incomingTab = makeTab('note', { noteId })
      }
      tabDrag = null
      if (!incomingTab) return

      if (zone !== 'center') {
        // Split target pane!
        if (sourceGroupId && sourceTabId) {
          const srcGroup = findGroup(layout, sourceGroupId)
          if (srcGroup && srcGroup.id === targetGroupId && srcGroup.tabs.length <= 1) return
          const moved = { ...incomingTab }
          captureActiveTabState(sourceGroupId)
          const resClose = closeTabInTree(layout, sourceGroupId, sourceTabId)
          layout = resClose.root
          const resSplit = splitGroupInTree(layout, targetGroupId, zone, moved)
          layout = resSplit.root
          activeGroupId = resSplit.group.id
        } else {
          const resSplit = splitGroupInTree(layout, targetGroupId, zone, incomingTab)
          layout = resSplit.root
          activeGroupId = resSplit.group.id
        }
        renderLayout(true)
        persistLayout()
        return
      }

      // Drop into center / tab bar of targetGroupId
      const targetGroup = findGroup(layout, targetGroupId)
      if (!targetGroup) return

      if (sourceGroupId && sourceTabId) {
        const srcGroup = findGroup(layout, sourceGroupId)
        if (!srcGroup) return
        if (srcGroup.id === targetGroup.id) {
          const fromIdx = targetGroup.tabs.findIndex(t => t.id === sourceTabId)
          if (fromIdx < 0) return
          const [item] = targetGroup.tabs.splice(fromIdx, 1)
          let toIdx = targetTabId ? targetGroup.tabs.findIndex(t => t.id === targetTabId) : targetGroup.tabs.length
          if (toIdx < 0) toIdx = targetGroup.tabs.length
          else if (!before) toIdx++
          targetGroup.tabs.splice(toIdx, 0, item)
          targetGroup.activeTabId = item.id
        } else {
          captureActiveTabState(sourceGroupId)
          const moved = { ...incomingTab }
          let toIdx = targetTabId ? targetGroup.tabs.findIndex(t => t.id === targetTabId) : targetGroup.tabs.length
          if (toIdx < 0) toIdx = targetGroup.tabs.length
          else if (!before) toIdx++
          targetGroup.tabs.splice(toIdx, 0, moved)
          targetGroup.activeTabId = moved.id
          layout = closeTabInTree(layout, sourceGroupId, sourceTabId).root
        }
        activeGroupId = targetGroup.id
        renderLayout(true)
        persistLayout()
      } else if (incomingTab.kind === 'note') {
        openNote(incomingTab.noteId, { groupId: targetGroupId, newTab: true })
      }
    }

    function buildSplitDom(node) {
      if (node.type === 'group') {
        const pane = panes.get(node.id) || createPaneDom(node)
        return pane.rootEl
      }
      const wrap = document.createElement('div')
      wrap.className = 'wb-split dir-' + node.dir
      wrap.dataset.sid = node.id

      node.children.forEach((child, idx) => {
        if (idx > 0) {
          const splitter = document.createElement('div')
          splitter.className = 'wb-splitter'
          splitter.title = '拖动调整分屏比例 · 双击均分'
          splitter.ondblclick = () => {
            node.sizes = node.children.map(() => +(100 / node.children.length).toFixed(2))
            applySplitSizes(wrap, node)
            persistLayout()
          }
          splitter.onpointerdown = e => {
            if (e.button !== 0) return
            e.preventDefault()
            splitter.setPointerCapture(e.pointerId)
            splitter.classList.add('dragging')
            const rect = wrap.getBoundingClientRect()
            const totalPx = Math.max(1, node.dir === 'h' ? rect.width : rect.height)
            const startPos = node.dir === 'h' ? e.clientX : e.clientY
            const startA = node.sizes[idx - 1]
            const startB = node.sizes[idx]
            const pairSum = startA + startB

            const onMove = ev => {
              const cur = node.dir === 'h' ? ev.clientX : ev.clientY
              const deltaPct = ((cur - startPos) / totalPx) * 100
              const minPct = Math.min(20, pairSum / 2.2)
              const nextA = Math.max(minPct, Math.min(pairSum - minPct, startA + deltaPct))
              node.sizes[idx - 1] = +nextA.toFixed(2)
              node.sizes[idx] = +(pairSum - nextA).toFixed(2)
              applySplitSizes(wrap, node)
            }
            const onEnd = () => {
              splitter.removeEventListener('pointermove', onMove)
              splitter.removeEventListener('pointerup', onEnd)
              splitter.removeEventListener('pointercancel', onEnd)
              splitter.classList.remove('dragging')
              persistLayout()
            }
            splitter.addEventListener('pointermove', onMove)
            splitter.addEventListener('pointerup', onEnd)
            splitter.addEventListener('pointercancel', onEnd)
          }
          wrap.append(splitter)
        }
        const childEl = buildSplitDom(child)
        childEl.style.flex = `${node.sizes[idx]} 1 0`
        wrap.append(childEl)
      })
      return wrap
    }

    function applySplitSizes(wrap, node) {
      const elems = Array.from(wrap.children).filter(el => !el.classList.contains('wb-splitter'))
      elems.forEach((el, i) => {
        el.style.flex = `${node.sizes[i]} 1 0`
      })
    }

    function renderLayout(forceContent = false) {
      const groups = allGroups(layout)
      const validIds = new Set(groups.map(g => g.id))
      if (!validIds.has(activeGroupId)) activeGroupId = groups[0]?.id

      // Destroy removed pane instances cleanly
      for (const [gid, pane] of panes.entries()) {
        if (!validIds.has(gid)) {
          pane.editor?.destroy()
          pane.rootEl.remove()
          panes.delete(gid)
        }
      }

      const sig = treeStructureSignature(layout)
      if (sig !== renderedTreeSig || !canvas.childElementCount) {
        renderedTreeSig = sig
        const dom = buildSplitDom(layout)
        canvas.replaceChildren(dom)
      }

      for (const group of groups) {
        const pane = panes.get(group.id)
        if (pane) mountPaneContent(group, pane, forceContent)
      }

      syncSingletonIds()
      renderDock()
      syncMobileBar()
    }

    // --- Tab & Navigation Commands ---
    function openNote(noteId, opts = {}) {
      const note = getNote(noteId)
      if (!note) return
      const group = (opts.groupId && findGroup(layout, opts.groupId)) || activeGroup()
      if (!group) return
      pushRecent(noteId)

      // Reuse existing tab in same group unless newTab or duplicate requested
      const existing = !opts.newTab && !opts.duplicate ? group.tabs.find(t => t.kind === 'note' && t.noteId === noteId) : null
      if (existing) {
        if (group.activeTabId !== existing.id) captureActiveTabState(group.id)
        group.activeTabId = existing.id
      } else {
        const cur = activeTab(group)
        if (!opts.newTab && !opts.duplicate && cur && (cur.kind === 'empty' || (!cur.pinned && cur.kind === 'note' && !opts.keepCurrent))) {
          captureActiveTabState(group.id)
          if (cur.kind === 'note' && cur.noteId && cur.noteId !== noteId) {
            const hist = (cur.history || [cur.noteId]).slice(0, (cur.historyIndex ?? 0) + 1)
            hist.push(noteId)
            cur.history = hist.slice(-30)
            cur.historyIndex = cur.history.length - 1
          } else {
            cur.history = [noteId]
            cur.historyIndex = 0
          }
          cur.kind = 'note'
          cur.noteId = noteId
          cur.reading = false
          cur.scrollTop = 0
          tabStates.delete(cur.id)
        } else {
          captureActiveTabState(group.id)
          const tab = makeTab('note', { noteId })
          group.tabs.push(tab)
          group.activeTabId = tab.id
        }
      }

      activeGroupId = group.id
      renderLayout(false)
      if (opts.emitFocus !== false) onFocusNote(noteId)
      persistLayout()
    }

    function openNoteInSplit(groupId, side = 'right', noteId = null) {
      const targetGroup = (groupId && findGroup(layout, groupId)) || activeGroup()
      if (!targetGroup) return
      const id = noteId || activeNoteId()
      const tab = id ? makeTab('note', { noteId: id }) : makeTab('empty')
      captureActiveTabState(targetGroup.id)
      const res = splitGroupInTree(layout, targetGroup.id, side, tab)
      layout = res.root
      activeGroupId = res.group.id
      if (id) pushRecent(id)
      renderLayout(false)
      if (id) onFocusNote(id)
      persistLayout()
    }

    function openTodosTab(splitSide = null) {
      const g = activeGroup()
      if (!g) return
      if (splitSide && !mobile.matches) {
        const res = splitGroupInTree(layout, g.id, splitSide, makeTab('todos'))
        layout = res.root
        activeGroupId = res.group.id
      } else {
        const existing = g.tabs.find(t => t.kind === 'todos')
        if (existing) {
          g.activeTabId = existing.id
        } else {
          const t = makeTab('todos')
          g.tabs.push(t)
          g.activeTabId = t.id
        }
      }
      renderLayout(false)
      persistLayout()
    }

    function newEmptyTab(groupId = activeGroupId) {
      const g = findGroup(layout, groupId) || activeGroup()
      if (!g) return
      captureActiveTabState(g.id)
      const t = makeTab('empty')
      g.tabs.push(t)
      g.activeTabId = t.id
      activeGroupId = g.id
      renderLayout(false)
      persistLayout()
    }

    function activateTab(groupId, tabId) {
      const g = findGroup(layout, groupId)
      if (!g || !g.tabs.some(t => t.id === tabId)) return
      if (g.activeTabId !== tabId) captureActiveTabState(g.id)
      g.activeTabId = tabId
      activeGroupId = g.id
      renderLayout(false)
      const t = activeTab(g)
      if (t?.kind === 'note' && t.noteId) {
        pushRecent(t.noteId)
        onFocusNote(t.noteId)
      }
      persistLayout()
    }

    function closeTab(groupId, tabId) {
      const g = findGroup(layout, groupId)
      const tab = g?.tabs.find(t => t.id === tabId)
      if (!tab || tab.pinned) return
      tabStates.delete(tabId)
      const res = closeTabInTree(layout, groupId, tabId)
      layout = res.root
      if (res.nextActiveGroupId) activeGroupId = res.nextActiveGroupId
      renderLayout(false)
      const next = activeTab()
      if (next?.kind === 'note' && next.noteId) onFocusNote(next.noteId)
      persistLayout()
    }

    function closePane(groupId) {
      const groups = allGroups(layout)
      if (groups.length <= 1) return
      const g = findGroup(layout, groupId)
      if (!g) return
      for (const t of g.tabs) tabStates.delete(t.id)
      g.tabs.length = 0
      layout = normalizeTree(layout) || makeGroup()
      activeGroupId = allGroups(layout)[0]?.id
      renderLayout(false)
      const next = activeTab()
      if (next?.kind === 'note' && next.noteId) onFocusNote(next.noteId)
      persistLayout()
    }

    function navigateHistory(groupId, delta) {
      const g = findGroup(layout, groupId) || activeGroup()
      const tab = activeTab(g)
      if (!tab || tab.kind !== 'note' || !Array.isArray(tab.history)) return
      const nextIdx = (tab.historyIndex ?? 0) + delta
      if (nextIdx < 0 || nextIdx >= tab.history.length) return
      const targetId = tab.history[nextIdx]
      const target = getNote(targetId)
      if (!target || target.deleted) return
      captureActiveTabState(g.id)
      tab.historyIndex = nextIdx
      tab.noteId = targetId
      tab.scrollTop = 0
      tabStates.delete(tab.id)
      renderLayout(false)
      onFocusNote(targetId)
      persistLayout()
    }

    function setReading(read) {
      const g = activeGroup()
      const tab = activeTab(g)
      const pane = activePane()
      if (!tab || !pane?.editor) return
      tab.reading = Boolean(read)
      pane.rootEl.classList.toggle('reading', tab.reading)
      pane.editor.setEditable(!tab.reading)
      if (pane.titleEl) pane.titleEl.readOnly = tab.reading
      renderTrail(g, tab, pane)
      syncMobileBar()
      persistLayout()
    }

    function setShowToolbarAll(show) {
      for (const pane of panes.values()) {
        pane.editor?.setShowToolbar(show)
      }
    }

    function refreshAllTodosViews() {
      for (const group of allGroups(layout)) {
        const t = activeTab(group)
        const pane = panes.get(group.id)
        if (t?.kind === 'todos' && pane) {
          const host = pane.pageEl.querySelector('.wb-todos-host')
          if (host) renderDockedTodosInto(host)
        }
      }
      if (dockState.open && dockState.tab === 'todos') renderDock()
    }

    function refreshAfterDataChange(preferredNoteId = null) {
      const liveIds = new Set(state().notes.filter(n => !n.deleted).map(n => n.id))
      if (preferredNoteId && getNote(preferredNoteId)) liveIds.add(preferredNoteId)
      for (const group of allGroups(layout)) {
        for (const tab of group.tabs) {
          if (tab.kind === 'note' && !liveIds.has(tab.noteId)) {
            tabStates.delete(tab.id)
            if (preferredNoteId && getNote(preferredNoteId)) {
              tab.noteId = preferredNoteId
            } else {
              tab.kind = 'empty'
              tab.noteId = null
            }
          } else if (tab.kind === 'note' && tab.noteId) {
            syncNoteAcrossPanes(tab.noteId)
          }
        }
      }
      renderLayout(false)
    }

    // --- Right Collapsible Dock (Outline / Backlinks / Todos / Info & Visual Diff) ---
    function toggleDock(tabName = null, forceOpen = null) {
      if (tabName && dockState.open && dockState.tab === tabName && forceOpen === null) {
        dockState.open = false
      } else {
        if (tabName) dockState.tab = tabName
        dockState.open = forceOpen !== null ? forceOpen : !dockState.open
      }
      applyDockVisibility()
      renderDock()
      persistLayout()
    }

    function applyDockVisibility() {
      rightDock.classList.toggle('collapsed', !dockState.open)
      rightGrip.classList.toggle('collapsed', !dockState.open)
      if (Number.isFinite(dockState.width)) {
        $('notes').style.setProperty('--right-dock', dockState.width + 'px')
      }
      rightDock.querySelectorAll('.rd-tabs button').forEach(b => {
        b.classList.toggle('active', b.dataset.dockTab === dockState.tab)
        b.setAttribute('aria-selected', String(b.dataset.dockTab === dockState.tab))
      })
    }

    function updateOutlineSpy() {
      const pane = activePane()
      if (!pane?.editor || !dockState.open || dockState.tab !== 'outline') return
      const headings = Array.from(pane.editor.element.querySelectorAll('h1,h2,h3,h4,h5,h6'))
      if (!headings.length) return
      const paperTop = pane.paperEl.getBoundingClientRect().top + 48
      let activeIdx = 0
      headings.forEach((h, i) => {
        if (h.getBoundingClientRect().top <= paperTop) activeIdx = i
      })
      rightBody.querySelectorAll('.chapter').forEach((btnEl, i) => {
        btnEl.classList.toggle('active', i === activeIdx)
      })
    }

    function renderDock() {
      applyDockVisibility()
      if (!dockState.open) return
      const note = activeNoteId() ? getNote(activeNoteId()) : null
      const pane = activePane()

      if (dockState.tab === 'outline') {
        const headings = pane?.editor ? pane.editor.getHeadings() : []
        rightBody.innerHTML =
          '<div class="rd-sec-head"><span>文章大纲（' + headings.length + '）</span>' +
            (headings.length
              ? '<span><button type="button" data-rd="foldAll">全部折叠</button><button type="button" data-rd="unfoldAll">展开</button></span>'
              : '') +
          '</div>' +
          (headings.length
            ? headings
                .map(
                  (h, i) =>
                    '<button type="button" class="chapter" data-rd-heading="' + i + '" style="padding-left:' + (h.level * 12 - 4) + 'px">' +
                    '<span>' + esc(h.text) + '</span></button>',
                )
                .join('')
            : '<p class="quiet">使用 # / ## / ### 或斜杠菜单添加标题，大纲将实时同步在此处。</p>')
        updateOutlineSpy()
        return
      }

      if (dockState.tab === 'backlinks') {
        if (!note || note.deleted) {
          rightBody.innerHTML = '<p class="quiet">打开一篇笔记以查看双向链接与反向引用。</p>'
          return
        }
        const idx = getKnowledge()
        const backs = idx.backlinks.get(note.id) || []
        const outs = idx.outgoing.get(note.id) || []
        const mentions = idx.unlinkedMentions(note)
        rightBody.innerHTML =
          '<div class="rd-sec-head"><span>反向链接 · ' + backs.length + '</span></div>' +
          (backs.length
            ? backs
                .map(
                  b =>
                    '<button type="button" class="rd-link-card" data-rd-open="' + esc(b.note.id) + '">' +
                    '<strong>↗ ' + esc(b.title) + '</strong><small>' + esc(b.snippet) + '</small></button>',
                )
                .join('')
            : '<p class="quiet">暂无其他笔记通过 [[双链]] 引用本笔记。</p>') +
          '<div class="rd-sec-head"><span>出链 · ' + outs.length + '</span></div>' +
          (outs.length
            ? outs
                .map(
                  o =>
                    '<button type="button" class="rd-link-card" data-rd-open="' + esc(o.note.id) + '">' +
                    '<strong>→ ' + esc(o.title) + '</strong><small>' + esc(o.snippet) + '</small></button>',
                )
                .join('')
            : '<p class="quiet">正文输入 [[ 可建立到任意笔记的双向链接。</p>') +
          '<div class="rd-sec-head"><span>潜在提及（未建链）· ' + mentions.length + '</span></div>' +
          (mentions.length
            ? mentions
                .map(
                  m =>
                    '<div class="rd-link-card">' +
                    '<div class="rd-mention-row"><strong data-rd-open="' + esc(m.note.id) + '" style="cursor:pointer">' + esc(m.title) + '</strong>' +
                    '<button type="button" class="rd-link-btn" data-rd-linkify="' + esc(m.note.id) + '">转为双链</button></div>' +
                    '<small>' + esc(m.snippet) + '</small></div>',
                )
                .join('')
            : '<p class="quiet">未检测到其他笔记中未链接的标题提及。</p>')
        return
      }

      if (dockState.tab === 'todos') {
        rightBody.innerHTML =
          '<div class="rd-sec-head"><span>今日待办</span><button type="button" data-wb="openTodosSplit">分屏展开</button></div><div id="rd-todos-wrap"></div>'
        renderDockedTodosInto(rightBody.querySelector('#rd-todos-wrap'))
        return
      }

      // Info & Visual History Diff
      if (!note || note.deleted) {
        rightBody.innerHTML = '<p class="quiet">打开一篇笔记以查看字数、内嵌图片与历史版本对比。</p>'
        return
      }
      const textStr = plain(note)
      const chars = textStr.replace(/\s/g, '').length
      const readMin = Math.max(1, Math.ceil(chars / 400))
      const imgs = pane?.editor ? Array.from(pane.editor.element.querySelectorAll('img')).map(im => ({ src: im.src, alt: im.alt })) : []
      const history = [...(note.history || [])].map((h, i) => ({ h, i })).sort((a, b) => b.h.updated - a.h.updated)

      rightBody.innerHTML =
        '<div class="rd-sec-head"><span>笔记统计</span></div>' +
        '<div class="rd-kv">' +
          '<span>字数</span><span>' + chars + ' 字</span>' +
          '<span>预计阅读</span><span>约 ' + readMin + ' 分钟</span>' +
          '<span>同步范围</span><span>' + (note.local ? '仅本机' : '参与云同步') + '</span>' +
          '<span>更新于</span><span>' + esc(date(note.updated)) + '</span>' +
        '</div>' +
        (imgs.length
          ? '<div class="rd-sec-head"><span>内嵌图片 · ' + imgs.length + '</span></div>' +
            '<div class="rd-gallery">' +
            imgs.map((im, i) => '<button type="button" class="rd-thumb" data-rd-img="' + i + '" title="灯箱查看"><img src="' + esc(im.src) + '" alt="' + esc(im.alt) + '"></button>').join('') +
            '</div>'
          : '') +
        '<div class="rd-sec-head"><span>历史版本 · ' + history.length + '</span></div>' +
        (history.length
          ? history
              .slice(0, 15)
              .map(
                ({ h, i }) =>
                  '<button type="button" class="rd-link-card" data-act="version" data-value="' + i + '">' +
                  '<strong>' + esc(date(h.updated)) + '</strong>' +
                  '<small>' + esc(h.title || globalThis.ToolboxEditor.text(h.html).slice(0, 36) || '历史版本') + '</small></button>',
              )
              .join('')
          : '<p class="quiet">编辑超过 1 分钟后会自动保存历史快照。</p>')
    }

    function syncMobileBar() {
      const pane = activePane()
      const show = mobile.matches && Boolean(pane?.editor) && !activeTab()?.reading
      mobileBar.classList.toggle('visible', show)
    }

    // --- Event Wiring for Dock, Resizers, Tab Menu, Mobile Bar ---
    rightDock.querySelector('.rd-tabs').addEventListener('click', e => {
      const b = e.target.closest('[data-dock-tab]')
      if (!b) return
      dockState.tab = b.dataset.dockTab
      renderDock()
      persistLayout()
    })

    rightBody.addEventListener('click', e => {
      const headBtn = e.target.closest('[data-rd-heading]')
      if (headBtn) {
        activeEditor()?.scrollToHeading(Number(headBtn.dataset.rdHeading))
        if (mobile.matches) toggleDock(null, false)
        return
      }
      const rdCmd = e.target.closest('[data-rd]')
      if (rdCmd) {
        if (rdCmd.dataset.rd === 'foldAll') activeEditor()?.foldAll()
        else if (rdCmd.dataset.rd === 'unfoldAll') activeEditor()?.unfoldAll()
        return
      }
      const openBtn = e.target.closest('[data-rd-open]')
      if (openBtn) {
        const id = openBtn.dataset.rdOpen
        if (e.ctrlKey || e.metaKey) openNoteInSplit(activeGroupId, 'right', id)
        else openNote(id)
        if (mobile.matches) toggleDock(null, false)
        return
      }
      const linkifyBtn = e.target.closest('[data-rd-linkify]')
      if (linkifyBtn) {
        const srcNote = getNote(linkifyBtn.dataset.rdLinkify)
        const target = activeNoteId() ? getNote(activeNoteId()) : null
        if (srcNote && target && target.title.trim()) {
          const escaped = target.title.trim().replace(/[.*+?^${}()|[\]\\]/g, '\\$&')
          const re = new RegExp(escaped)
          const replaced = srcNote.html.replace(re, '<a data-note-id="' + esc(target.id) + '" class="te-wikilink">' + esc(target.title.trim()) + '</a>')
          if (replaced !== srcNote.html) {
            onRevise(srcNote, { html: replaced })
            syncNoteAcrossPanes(srcNote.id)
            renderDock()
          }
        }
        return
      }
      const imgBtn = e.target.closest('[data-rd-img]')
      if (imgBtn) {
        const im = activeEditor()?.element.querySelectorAll('img')[Number(imgBtn.dataset.rdImg)]
        if (im) globalThis.ToolboxEditor.openLightbox(im.src, im.alt, '')
        return
      }
    })

    rightBody.addEventListener('change', e => {
      const cb = e.target.closest('[data-dock-todo-id]')
      if (cb) onToggleTodo(cb.dataset.dockTodoId)
    })

    rightBody.addEventListener('submit', e => {
      const form = e.target.closest('[data-dock-todo-form]')
      if (!form) return
      e.preventDefault()
      const inp = form.querySelector('input')
      const val = inp.value.trim()
      if (!val) return
      inp.value = ''
      onQuickAddTodo(val)
    })

    // Right dock width drag resizer
    rightGrip.onpointerdown = e => {
      if (e.button !== 0) return
      e.preventDefault()
      rightGrip.setPointerCapture(e.pointerId)
      const onMove = ev => {
        const w = Math.max(220, Math.min(440, innerWidth - ev.clientX))
        dockState.width = Math.round(w)
        $('notes').style.setProperty('--right-dock', dockState.width + 'px')
      }
      const onEnd = () => {
        rightGrip.removeEventListener('pointermove', onMove)
        rightGrip.removeEventListener('pointerup', onEnd)
        rightGrip.removeEventListener('pointercancel', onEnd)
        persistLayout()
      }
      rightGrip.addEventListener('pointermove', onMove)
      rightGrip.addEventListener('pointerup', onEnd)
      rightGrip.addEventListener('pointercancel', onEnd)
    }

    // Workbench delegated button clicks
    canvas.addEventListener('click', e => {
      const b = e.target.closest('[data-wb]')
      if (!b || b.disabled) return
      const cmd = b.dataset.wb
      const gid = b.dataset.gid || activeGroupId
      if (cmd === 'newTab') newEmptyTab(gid)
      else if (cmd === 'splitRight') openNoteInSplit(gid, 'right')
      else if (cmd === 'closePane') closePane(gid)
      else if (cmd === 'back') navigateHistory(gid, -1)
      else if (cmd === 'fwd') navigateHistory(gid, 1)
      else if (cmd === 'palette') onOpenPalette('')
      else if (cmd === 'openTodosTab') openTodosTab(null)
    })

    rightDock.addEventListener('click', e => {
      const b = e.target.closest('[data-wb="openTodosSplit"]')
      if (b) openTodosTab('right')
    })

    // Tab context menu actions
    tabMenu.addEventListener('click', e => {
      const b = e.target.closest('[data-tact]')
      if (!b || !menuTarget) return
      const { groupId, tabId } = menuTarget
      const g = findGroup(layout, groupId)
      const tab = g?.tabs.find(t => t.id === tabId)
      closeTabMenu()
      if (!g || !tab) return
      const act = b.dataset.tact
      if (act === 'splitH') openNoteInSplit(groupId, 'right', tab.noteId)
      else if (act === 'splitV') openNoteInSplit(groupId, 'bottom', tab.noteId)
      else if (act === 'duplicateRight') openNoteInSplit(groupId, 'right', tab.noteId)
      else if (act === 'pin') {
        tab.pinned = !tab.pinned
        renderLayout(false)
        persistLayout()
      } else if (act === 'locate' && tab.noteId) {
        const n = getNote(tab.noteId)
        if (n) ctx.onLocate(n)
      } else if (act === 'close') closeTab(groupId, tabId)
      else if (act === 'closeOthers') {
        g.tabs = g.tabs.filter(t => t.id === tabId || t.pinned)
        g.activeTabId = tabId
        renderLayout(false)
        persistLayout()
      } else if (act === 'closeRight') {
        const idx = g.tabs.findIndex(t => t.id === tabId)
        g.tabs = g.tabs.filter((t, i) => i <= idx || t.pinned)
        if (!g.tabs.some(t => t.id === g.activeTabId)) g.activeTabId = tabId
        renderLayout(false)
        persistLayout()
      }
    })

    document.addEventListener('pointerdown', e => {
      if (!tabMenu.hidden && !tabMenu.contains(e.target)) closeTabMenu()
    }, true)

    // Mobile touch formatting bar
    mobileBar.addEventListener('mousedown', e => e.preventDefault())
    mobileBar.addEventListener('click', e => {
      const b = e.target.closest('[data-mtool]')
      if (!b) return
      const ed = activeEditor()
      if (!ed) return
      const tool = b.dataset.mtool
      if (tool === 'h1' || tool === 'h2') {
        const sel = panes.get(activeGroupId)?.toolbarEl?.querySelector('.te-format') || ed.root.querySelector('.te-format')
        if (sel) {
          sel.value = tool
          sel.dispatchEvent(new Event('change'))
        }
      } else {
        ed.execute(tool)
      }
    })

    function hydrate(initialNoteId = null) {
      for (const pane of panes.values()) pane.editor?.destroy()
      panes.clear()
      tabStates.clear()
      renderedTreeSig = ''

      const saved = prefs().workbench
      const validIds = new Set(state().notes.filter(n => !n.deleted).map(n => n.id))
      if (initialNoteId && getNote(initialNoteId)) validIds.add(initialNoteId)

      const hadSavedLayout = Boolean(saved?.layout)
      layout = sanitizeLayout(saved?.layout, validIds, initialNoteId)
      const groups = allGroups(layout)
      activeGroupId = groups.some(g => g.id === saved?.activeGroupId) ? saved.activeGroupId : groups[0].id
      dockState = {
        open: Boolean(saved?.dock?.open) && !mobile.matches,
        width: Number.isFinite(saved?.dock?.width) ? saved.dock.width : 272,
        tab: ['outline', 'backlinks', 'todos', 'info'].includes(saved?.dock?.tab) ? saved.dock.tab : 'outline',
      }
      recentIds = Array.isArray(saved?.recent) ? saved.recent.filter(id => validIds.has(id)) : initialNoteId ? [initialNoteId] : []
      if (initialNoteId) {
        const curTab = activeTab()
        if (curTab?.kind !== 'note' || curTab.noteId !== initialNoteId) {
          // If initialNoteId is already open in another pane, focus that pane instead of overwriting a sibling pane.
          const activeMatch = groups.find(g => {
            const t = activeTab(g)
            return t?.kind === 'note' && t.noteId === initialNoteId
          })
          const anyMatch = activeMatch || groups.find(g => g.tabs.some(t => t.kind === 'note' && t.noteId === initialNoteId))
          if (anyMatch) {
            activeGroupId = anyMatch.id
            if (!activeMatch) {
              const targetTab = anyMatch.tabs.find(t => t.kind === 'note' && t.noteId === initialNoteId)
              if (targetTab) anyMatch.activeTabId = targetTab.id
            }
          } else if (!hadSavedLayout || getNote(initialNoteId)?.deleted) {
            const g = activeGroup()
            if (g) {
              const t = makeTab('note', { noteId: initialNoteId })
              g.tabs = [t]
              g.activeTabId = t.id
            }
          }
        }
      }
      applyDockVisibility()
    }

    function fitAllTitles() {
      for (const pane of panes.values()) {
        if (pane.titleEl) fitTitle(pane.titleEl)
      }
    }

    return {
      hydrate,
      renderLayout,
      openNote,
      openNoteInSplit,
      openTodosTab,
      newEmptyTab,
      closeTab,
      closePane,
      navigateHistory,
      setReading,
      setShowToolbarAll,
      syncNoteAcrossPanes,
      refreshAllTodosViews,
      refreshAfterDataChange,
      toggleDock,
      renderDock,
      captureAll,
      syncPrefs,
      flushActive,
      fitAllTitles,
      activeGroup,
      activeTab,
      activePane,
      activeEditor,
      activeNoteId,
      getRecentIds: () => recentIds,
      getDockState: () => dockState,
      equalizeSplits: () => {
        const eq = node => {
          if (node.type === 'split') {
            node.sizes = node.children.map(() => +(100 / node.children.length).toFixed(2))
            node.children.forEach(eq)
          }
        }
        eq(layout)
        renderedTreeSig = ''
        renderLayout(false)
        persistLayout()
      },
      destroyAll: () => {
        for (const pane of panes.values()) pane.editor?.destroy()
        panes.clear()
        renderedTreeSig = ''
      },
    }
  }

  globalThis.ToolboxWorkbench = Object.freeze({
    makeTab,
    makeGroup,
    makeSplit,
    allGroups,
    findGroup,
    normalizeTree,
    splitGroupInTree,
    closeTabInTree,
    sanitizeLayout,
    createWorkbench,
  })
})()
