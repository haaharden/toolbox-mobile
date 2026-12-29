// The document format is a small HTML subset. Every external source (including
// Drive, pasted content and old archives) goes through the same allowlist.
(() => {
  'use strict'

  const tags = new Set('p div br hr h1 h2 h3 h4 h5 h6 strong em u s sub sup mark blockquote pre code ul ol li table caption thead tbody tfoot tr th td figure figcaption img a'.split(' '))
  const aliases = new Map([['b','strong'], ['i','em'], ['strike','s'], ['del','s'], ['article','div'], ['section','div']])
  const skip = new Set('form input script style iframe object embed noscript svg math template head link meta base audio video canvas textarea title select button'.split(' '))
  const single = new Set(['br','hr','img'])
  const blocks = new Set('p div h1 h2 h3 h4 h5 h6 hr pre blockquote li ul ol table tr figure figcaption'.split(' '))
  const entities = {'&':'&amp;', '<':'&lt;', '>':'&gt;', '"':'&quot;', "'":'&#39;'}
  const escape = value => String(value ?? '').replace(/[&<>"']/g, c => entities[c])

  function inert(html) {
    // A template fragment has no active document, even for <img> and <iframe>.
    const template = document.createElement('template')
    template.innerHTML = String(html ?? '')
    return template.content
  }

  function urlOf(input) {
    const raw = String(input || '').trim()
    if (!/^(?:https?:\/\/|mailto:)/i.test(raw)) return ''
    try {
      const url = new URL(raw)
      if (url.username || url.password || !['https:', 'http:', 'mailto:'].includes(url.protocol)) return ''
      return url.href
    } catch {
      return ''
    }
  }

  function localImage(src) {
    return /^data:image\/(?:png|jpe?g|webp|gif);base64,[a-z0-9+/]+=*$/i.test(src || '')
  }

  // Typing should not revalidate all embedded photographs on every keystroke.
  const verified = new WeakMap()
  function serialize(parent, depth = 0) {
    if (depth > 80) return escape(parent.textContent)
    let output = ''
    for (const node of parent.childNodes) {
      if (node.nodeType === 3) {
        output += escape(node.data)
        continue
      }
      if (node.nodeType !== 1 || node.namespaceURI !== 'http://www.w3.org/1999/xhtml') continue
      const raw = node.localName
      if (skip.has(raw)) continue
      const tag = aliases.get(raw) || raw
      let body = serialize(node, depth + 1)
      // Extract only semantic emphasis from pasted spans and Chromium typing.
      if (tag === 'span') {
        const style = node.style
        if (style.fontWeight === 'bold' || Number(style.fontWeight) >= 600) body = '<strong>' + body + '</strong>'
        if (style.fontStyle === 'italic') body = '<em>' + body + '</em>'
        if (style.textDecorationLine.includes('underline')) body = '<u>' + body + '</u>'
        if (style.textDecorationLine.includes('line-through')) body = '<s>' + body + '</s>'
        if (style.backgroundColor && !['transparent','rgba(0, 0, 0, 0)'].includes(style.backgroundColor)) body = '<mark>' + body + '</mark>'
      }
      if (!tags.has(tag)) {
        output += body
        continue
      }
      let attrs = ''
      if (tag === 'a') {
        const href = urlOf(node.getAttribute('href'))
        if (!href) {
          output += body
          continue
        }
        attrs = ' href="' + escape(href) + '" rel="noopener noreferrer"'
      }
      if (tag === 'img') {
        const src = node.getAttribute('src')
        const alt = escape(node.getAttribute('alt') || '')
        if (verified.get(node) !== src && !localImage(src)) {
          output += alt
          continue
        }
        verified.set(node,src)
        attrs = ' src="' + src + '" alt="' + alt + '"'
      }
      if (tag === 'td' || tag === 'th') {
        for (const name of ['rowspan','colspan']) {
          const count = Number(node.getAttribute(name))
          if (Number.isInteger(count) && count > 1 && count <= 100) attrs += ' ' + name + '="' + count + '"'
        }
      }
      if (tag === 'ol' && /^-?\d{1,8}$/.test(node.getAttribute('start'))) attrs += ' start="' + node.getAttribute('start') + '"'
      output += '<' + tag + attrs + '>' + (single.has(tag) ? '' : body + '</' + tag + '>')
    }
    return output
  }

  function clean(html) {
    return serialize(inert(html))
  }

  function text(html) {
    // Most short notes are a single paragraph. No markup/entity parsing is
    // needed for their plain-text search preview; rich content uses the allowlist.
    const single = /^<p>([^<&\0]*)<\/p>$/.exec(html)
    if (single) return single[1].replace(/\s+/g,' ').trim()
    const fragment = inert(clean(html))
    for (const img of fragment.querySelectorAll('img')) img.replaceWith(img.alt || '图片')
    for (const elem of fragment.querySelectorAll('br,hr,p,div,li,h1,h2,h3,h4,h5,h6,blockquote,pre,tr,td,th,figcaption')) elem.after(' ')
    return fragment.textContent.replace(/\s+/g,' ').trim()
  }

  function exportHTML(title, html) {
    const label = escape(title || '未命名笔记')
    return '<!doctype html><html lang="zh-CN"><head><meta charset="utf-8">' +
      '<meta name="viewport" content="width=device-width,initial-scale=1">' +
      '<meta http-equiv="Content-Security-Policy" content="default-src \'none\'; style-src \'unsafe-inline\'; img-src data:">' +
      '<title>' + label + '</title><style>body{max-width:43em;margin:8vh auto;padding:0 5vw;color:#26312e;font:17px/1.85 system-ui,sans-serif;overflow-wrap:anywhere}h1,h2,h3{line-height:1.4}a{color:#216147}pre,code{background:#f2f4f2;border-radius:4px;white-space:pre-wrap}pre{padding:1em}blockquote{border-left:3px solid #85a794;margin-left:0;padding-left:1em}table{border-collapse:collapse;width:100%}th,td{border:1px solid #cedbd5;padding:.4em .6em;text-align:left}img{max-width:100%;height:auto}figure{margin:1em 0}figcaption{font-size:.9em;text-align:center}</style></head>' +
      '<body><h1>' + label + '</h1>' + clean(html) + '</body></html>'
  }

  // Portable Markdown for plain documents, lists, quotes, local images and tables.
  // Raw HTML in Markdown is text. Imported HTML files use clean() directly.
  function ticks(text, min) {
    for (const run of text.matchAll(/`+/g)) min = Math.max(min, run[0].length + 1)
    return '`'.repeat(min)
  }
  const mdText = value => value.replace(/[\\`*_\[\]~|=#]/g,'\\$&').replace(/^(\s*)([-+>]) /gm,'$1\\$2 ')
  function markdown(html) {
    function children(elem, depth = 0) {
      const pieces = []
      for (const node of elem.childNodes) {
        let piece = visit(node, depth)
        if (pieces.at(-1)?.endsWith('\n\n')) piece = piece.replace(/^\n{1,2}/,'')
        if (piece) pieces.push(piece)
      }
      return pieces.join('')
    }
    function visit(node, depth) {
      if (node.nodeType === 3) return mdText(node.data)
      const tag = node.localName
      if (tag === 'br') return '  \n'
      if (tag === 'hr') return '\n\n---\n\n'
      if (tag === 'img' || tag === 'a') {
        const dest = (node.getAttribute(tag === 'a' ? 'href' : 'src') || '').replace(/\(/g,'%28').replace(/\)/g,'%29')
        return (tag === 'a' ? '[' + children(node) : '![' + mdText(node.alt)) + '](' + dest + ')'
      }
      if (tag === 'pre' || tag === 'code') {
        const copy = node.cloneNode(true)
        for (const br of copy.querySelectorAll('br')) br.replaceWith('\n')
        const raw = copy.textContent
        const fence = ticks(raw, tag === 'pre' ? 3 : 1)
        return tag === 'pre' ? '\n\n' + fence + '\n' + raw + '\n' + fence + '\n\n' : fence + raw + fence
      }
      if (tag === 'ul' || tag === 'ol') {
        let n = node.start || 1
        const pad = '    '.repeat(depth)
        const lines = Array.from(node.children, li => {
          const marker = tag === 'ol' ? n++ + '. ' : '- '
          const content = children(li, depth + 1).trim()
          return pad + marker + content.replace(/\n{2,}/g, '\n')
        })
        return (depth ? '\n' : '\n\n') + lines.join('\n') + (depth ? '' : '\n\n')
      }
      if (tag === 'table') {
        const rows = Array.from(node.rows)
        if (!rows.length) return ''
        const width = rows.reduce((max,row) => Math.max(max,row.cells.length), 0)
        const lines = rows.map(row => {
          const values = Array.from({length: width}, (_, idx) => row.cells[idx] ? children(row.cells[idx]).trim().replace(/\n+/g,'<br>') : '')
          return '| ' + values.join(' | ') + ' |'
        })
        lines.splice(1,0,'| ' + Array(width).fill('---').join(' | ') + ' |')
        return '\n\n' + lines.join('\n') + '\n\n'
      }
      const inner = children(node, depth)
      if (tag === 'blockquote') return '\n\n' + inner.trim().replace(/^/gm, '> ') + '\n\n'
      if (/^h[1-6]$/.test(tag)) return '\n\n' + '#'.repeat(Number(tag[1])) + ' ' + inner.trim() + '\n\n'
      const marker = {strong:'**',em:'*',s:'~~',mark:'=='}[tag]
      if (marker) return marker + inner + marker
      if (['u','sub','sup'].includes(tag)) return '<' + tag + '>' + inner + '</' + tag + '>'
      return blocks.has(tag) ? inner + '\n\n' : inner
    }
    return children(inert(clean(html))).trim()
  }

  function inline(text, level = 0) {
    if (level > 8) return escape(text)
    // Keep generated data URIs atomic and long prose lines as plain text.
    // Formatting patterns should never backtrack over embedded image bytes.
    if (text.length > 16384) {
      let content = '', offset = 0
      const images = /!\[([^\]\n]{0,512})\]\((data:image\/(?:png|jpe?g|webp|gif);base64,[a-z0-9+/]+=*)\)/gi
      for (const match of text.matchAll(images)) {
        content += inline(text.slice(offset,match.index), level + 1)
        content += '<img src="' + match[2] + '" alt="' + escape(match[1]) + '">'
        offset = match.index + match[0].length
      }
      return content + (offset ? inline(text.slice(offset), level + 1) : escape(text))
    }
    const tokens = /\\([\\`*_\[\]~|=#\-+>])|(!?)\[([^\]\n]{0,512})\]\(([^)\n]*)\)|(`+)([^`\n]+)\5|(\*\*|__|~~|==|\*|_)(?=\S)(.+?)\7|<(u|sub|sup)>(.+?)<\/\9>|<br\s*\/?>/g
    let result = '', last = 0, m
    while ((m = tokens.exec(text))) {
      result += escape(text.slice(last, m.index))
      if (m[1]) result += escape(m[1])
      else if (m[3] !== undefined) {
        const href = urlOf(m[4]), alt = escape(m[3])
        if (m[2] && localImage(m[4])) result += '<img src="' + m[4] + '" alt="' + alt + '">'
        else if (href) result += '<a href="' + escape(href) + '">' + (alt || escape(href)) + '</a>'
        else result += alt
      } else if (m[5]) result += '<code>' + escape(m[6]) + '</code>'
      else if (m[7] || m[9]) {
        const tag = m[9] || {'**':'strong','__':'strong','~~':'s','==':'mark','*':'em','_':'em'}[m[7]]
        result += '<' + tag + '>' + inline(m[8] || m[10], level + 1) + '</' + tag + '>'
      } else result += '<br>'
      last = tokens.lastIndex
    }
    return result + escape(text.slice(last))
  }

  function fromMarkdown(raw) {
    const lines = String(raw ?? '').replace(/^\uFEFF/,'').replace(/\r\n?/g,'\n').split('\n')
    let index = 0, html = ''
    const list = /^(\s*)([-+*]|\d+[.)])\s+(.*)$/
    const tableRow = (line, tag) => {
      const cells = line.trim().replace(/^\||\|$/g, '').split(/(?<!\\)\|/)
      return '<tr>' + cells.map(cell => '<' + tag + '>' + inline(cell.trim()) + '</' + tag + '>').join('') + '</tr>'
    }
    function listBlock(indent, depth = 0) {
      const number = parseInt(lines[index].match(list)[2],10)
      const tag = Number.isInteger(number) ? 'ol' : 'ul'
      let content = '<' + tag + (tag === 'ol' && number !== 1 ? ' start="' + number + '"' : '') + '>'
      while (index < lines.length) {
        const item = lines[index].match(list)
        if (!item || item[1].length !== indent || (/^\d/.test(item[2]) ? 'ol' : 'ul') !== tag) break
        index++
        content += '<li>' + inline(item[3])
        const next = lines[index]?.match(list)
        if (next && next[1].length > indent && depth < 12) content += listBlock(next[1].length, depth + 1)
        content += '</li>'
      }
      return content + '</' + tag + '>'
    }
    let paragraph = []
    function flush() {
      if (paragraph.length) html += '<p>' + paragraph.map(line => inline(line.trimEnd())).join('<br>') + '</p>'
      paragraph = []
    }
    while (index < lines.length) {
      const line = lines[index]
      const fence = line.match(/^ {0,3}(`{3,}|~{3,})/)
      const heading = line.match(/^(#{1,6})\s+(.*)$/)
      const item = line.match(list)
      const table = line.includes('|') && /^\s*\|?\s*:?-{3,}:?\s*(\|\s*:?-{3,}:?\s*)+\|?\s*$/.test(lines[index + 1] || '')
      if (line.trim() && !fence && !heading && !item && !table && !/^(>|\s*(?:-{3,}|\*{3,}|_{3,})\s*$)/.test(line)) {
        paragraph.push(line)
        index++
        continue
      }
      flush()
      if (fence) {
        index++
        const code = []
        while (index < lines.length && !lines[index].trim().startsWith(fence[1])) code.push(lines[index++])
        html += '<pre>' + escape(code.join('\n')) + '</pre>'
        index++
      } else if (table) {
        html += '<table><thead>' + tableRow(line,'th') + '</thead><tbody>'
        index += 2
        while (index < lines.length && lines[index].includes('|')) html += tableRow(lines[index++],'td')
        html += '</tbody></table>'
      } else if (item) html += listBlock(item[1].length)
      else if (line.startsWith('>')) {
        const quote = []
        while (index < lines.length && lines[index].startsWith('>')) quote.push(inline(lines[index++].replace(/^> ?/,'')))
        html += '<blockquote>' + quote.join('<br>') + '</blockquote>'
      } else {
        if (heading) {
          const tag = 'h' + heading[1].length
          html += '<' + tag + '>' + inline(heading[2]) + '</' + tag + '>'
        } else if (line.trim()) html += '<hr>'
        index++
      }
    }
    flush()
    return clean(html)
  }

  // Every command, including insertion, uses the WebView editing transaction so
  // the OS keyboard, composition, spelling corrections and native undo agree.
  const icons = {
    bold: 'M6 4h8a4 4 0 0 1 0 8H6z M6 12h9a4 4 0 0 1 0 8H6z',
    italic: 'M10 4h9M5 20h9M14.5 4l-5 16',
    underline: 'M6 4v7a6 6 0 0 0 12 0V4M4 21h16',
    strikeThrough: 'M17 6c-.8-2-3-3-5-3C5 3 5 9 10 10M15 13c5 1 4 7-3 7-3 0-5-1-6-3M3 12h18',
    highlight: 'm10 15-5-5 8-8 7 7-8 8zM6 11l-3 5h6l2-2M3 21h18',
    insertUnorderedList: 'M9 6h12M9 12h12M9 18h12M3 6h1M3 12h1M3 18h1',
    insertOrderedList: 'M10 7h11M10 17h11M3 5l2-1v6M3 10h4M3 15c0-3 5-3 4 0L3 20h4',
    blockquote: 'M4 10h6v6H4v-6c0-3 1-5 4-6M14 10h6v6h-6v-6c0-3 1-5 4-6',
    pre: 'm7 7-5 5 5 5M17 7l5 5-5 5M14 4l-4 16',
    link: 'M13 5l1-1a4.5 4.5 0 0 1 6 6l-4 4a4.5 4.5 0 0 1-6 0M11 19l-1 1a4.5 4.5 0 0 1-6-6l4-4a4.5 4.5 0 0 1 6 0',
    image: 'M3 5q0-2 2-2h14q2 0 2 2v14q0 2-2 2H5q-2 0-2-2zM3 17l6-6 5 5 3-3 4 4M15 7a1.5 1.5 0 1 0 0 3 1.5 1.5 0 0 0 0-3',
    table: 'M3 4h18v16H3zM3 10h18M3 15h18M9 10v10M15 10v10',
    divider: 'M3 12h18',
    removeFormat: 'M6 4h13M13 4l-5 16H4m4 0h3M15 15l6 6M15 21l6-6',
    undo: 'M3 11h11a6 6 0 0 1 0 12M9 5l-6 6 6 6',
    redo: 'M21 11H10a6 6 0 0 0 0 12M15 5l6 6-6 6',
    more: 'M4 12h1m6 0h1m6 0h1'
  }
  const commands = [
    ['bold','加粗','Ctrl+B'], ['italic','斜体','Ctrl+I'], ['underline','下划线','Ctrl+U'],
    ['highlight','高亮'], ['insertUnorderedList','项目列表','Ctrl+Shift+8'], ['insertOrderedList','编号列表','Ctrl+Shift+7'],
    ['blockquote','引用'], ['pre','代码块'], ['link','链接','Ctrl+K'], ['image','图片'],
    ['table','表格'], ['divider','分隔线'], ['strikeThrough','删除线'], ['removeFormat','清除格式'],
    ['undo','撤销','Ctrl+Z'], ['redo','重做','Ctrl+Y']
  ]
  const styleNames = {p:'正文',h1:'标题 1',h2:'标题 2',h3:'标题 3',blockquote:'引用',pre:'代码块'}

  function el(tag, cls, label) {
    const elem = document.createElement(tag)
    if (cls) elem.className = cls
    if (label) elem.textContent = label
    return elem
  }

  function mount(container, { html = '', onChange = () => {}, onReadLink = () => {}, placeholder = '开始书写…' } = {}) {
    const root = el('div','te-root')
    const toolbar = el('div','te-tools')
    const moreTools = el('div','te-extra')
    const body = el('div','te-body')
    const picker = el('input')
    const hint = el('div','te-hint')
    const buttons = new Map()
    const format = el('select','te-format')
    const owner = new AbortController()
    const listen = (node, type, fn) => node.addEventListener(type, fn, {signal:owner.signal})
    let range, last = clean(html), composing = false, alertTimer, scheduled = 0
    const active = () => !owner.signal.aborted && body.isConnected
    const inside = node => !!node && (node === body || body.contains(node))
    picker.hidden = true
    picker.type = 'file'
    picker.accept = 'image/png,image/jpeg,image/webp,image/gif'
    hint.setAttribute('role', 'status')
    hint.hidden = true
    toolbar.setAttribute('role','group')
    toolbar.setAttribute('aria-label','正文排版')
    format.setAttribute('aria-label','段落样式')
    for (const [value, title] of Object.entries(styleNames)) format.add(new Option(title,value))
    toolbar.append(format)
    function makeButton(id, label, shortcut) {
      const button = el('button','te-btn')
      button.type = 'button'
      button.title = shortcut ? label + ' (' + shortcut + ')' : label
      button.dataset.tool = id
      button.setAttribute('aria-label',label)
      button.innerHTML = '<svg viewBox="0 0 24 24" width="17" height="17" fill="none" stroke="currentColor" stroke-width="' +
        (id === 'bold' ? '2.8' : id === 'more' ? '3.5' : '1.85') + '" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="' + icons[id] + '"/></svg>'
      listen(button,'mousedown',event => event.preventDefault())
      listen(button,'click',() => execute(id))
      buttons.set(id, button)
      return button
    }
    for (const info of commands) toolbar.append(makeButton(...info))
    const more = makeButton('more','更多格式')
    more.setAttribute('aria-expanded','false')
    toolbar.append(more,moreTools)
    body.setAttribute('role','textbox')
    body.setAttribute('aria-label','笔记正文')
    body.setAttribute('aria-multiline','true')
    body.setAttribute('aria-placeholder', placeholder)
    body.dataset.placeholder = placeholder
    body.contentEditable = 'true'
    // Chromium toggles a background color within spans but leaves an outer
    // <mark> in place. Normalize only the editing surface, never the stored HTML.
    const editable = source => source.replaceAll('<mark>','<span style="background-color: rgb(249, 230, 169)">')
      .replaceAll('</mark>','</span>')
    body.innerHTML = editable(last)
    root.append(toolbar,hint,body,picker)
    container.replaceChildren(root)

    function arrange() {
      if (!active()) return
      const width = toolbar.clientWidth
      const itemWidth = buttons.get('bold').getBoundingClientRect().width + 2
      if (width <= 0 || itemWidth < 3) return
      const space = Math.floor((width - format.offsetWidth - 4) / itemWidth)
      const count = space < commands.length ? Math.max(0,space - 1) : commands.length
      if (toolbar.dataset.count === String(count)) return
      toolbar.dataset.count = String(count)
      for (const [i,[id]] of commands.entries()) {
        const button = buttons.get(id)
        if (i < count) toolbar.insertBefore(button,more)
        else moreTools.append(button)
      }
      more.hidden = count === commands.length
      expand(false)
    }
    function expand(show) {
      moreTools.hidden = !show
      more.setAttribute('aria-expanded', String(show))
    }
    const resize = new ResizeObserver(arrange)
    resize.observe(toolbar)
    arrange()

    function announce(message) {
      clearTimeout(alertTimer)
      hint.hidden = false
      hint.textContent = message
      alertTimer = setTimeout(() => { hint.hidden = true }, 4200)
    }
    function remember() {
      const sel = document.getSelection()
      if (sel?.rangeCount && inside(sel.anchorNode) && inside(sel.focusNode)) range = sel.getRangeAt(0).cloneRange()
    }
    function focus() {
      if (!active()) return
      const saved = range?.cloneRange()
      body.focus({preventScroll:true})
      const sel = document.getSelection()
      if (saved && inside(saved.commonAncestorContainer)) {
        sel.removeAllRanges()
        sel.addRange(saved)
      } else sel.collapse(body,body.childNodes.length)
      remember()
    }
    // Store a structural cursor, not a character offset through the whole document.
    function bookmark() {
      if(!range || !inside(range.startContainer)) return null
      const path=[]
      for(let n=range.startContainer;n!==body;n=n.parentNode) {
        if(!n?.parentNode||path.length>=64) return null
        path.push(Array.prototype.indexOf.call(n.parentNode.childNodes,n))
      }
      return {path:path.reverse(),offset:range.startOffset}
    }
    function resume(cursor,activate) {
      if(!Array.isArray(cursor?.path)||cursor.path.length>64||!Number.isInteger(cursor.offset)) return
      let node=body
      for(const index of cursor.path) {
        if(!Number.isInteger(index)||!(node=node.childNodes[index])) return
      }
      if(cursor.offset<0||cursor.offset>(node.nodeType===3?node.length:node.childNodes.length))return
      range=document.createRange()
      range.setStart(node,cursor.offset);range.collapse(true)
      if(activate && body.isContentEditable) focus()
    }
    function near(selector) {
      const node = range?.startContainer
      if (!inside(node)) return null
      const elem = node.nodeType === 1 ? node : node.parentElement
      const match = elem?.closest(selector)
      return inside(match) ? match : null
    }
    function update() {
      scheduled = 0
      if (!active()) return
      const block = near('p,h1,h2,h3,pre,blockquote')?.localName
      format.value = block || 'p'
      for (const id of ['bold','italic','underline','strikeThrough','insertOrderedList','insertUnorderedList']) {
        buttons.get(id).setAttribute('aria-pressed',String(document.queryCommandState(id)))
      }
      for (const [id, tag] of [['pre','pre'],['blockquote','blockquote'],['highlight','mark'],['link','a'],['table','table']]) {
        const pressed = near(tag) || (id === 'highlight' && near('span')?.style.backgroundColor === 'rgb(249, 230, 169)')
        buttons.get(id).setAttribute('aria-pressed',String(Boolean(pressed)))
      }
    }
    function save() {
      remember()
      if (!scheduled) scheduled = requestAnimationFrame(update)
    }
    function emptyState() {
      body.classList.toggle('te-empty', !body.textContent && !body.querySelector('img,hr,table,li,blockquote,pre'))
    }
    function getHTML() {
      return serialize(body)
    }
    function changed() {
      if (!active()) return
      emptyState()
      save()
      if (composing) return
      const value = getHTML()
      if (last !== value) {
        last = value
        onChange(value)
      }
    }
    function exec(name, value = '') {
      focus()
      if (!active()) return
      document.execCommand(name, false, value)
      changed()
    }
    function insert(html) {
      exec('insertHTML', editable(html))
    }
    function block(tag) {
      exec('formatBlock', tag)
    }
    function chooseBlock(tag) {
      block(near(tag) ? 'p' : tag)
    }
    function selectNode(node, contents = true) {
      range = document.createRange()
      if (contents) range.selectNodeContents(node)
      else range.selectNode(node)
    }
    function selectStart(node) {
      if (!inside(node)) return
      selectNode(node)
      range.collapse(true)
      focus()
    }

    function dialog(heading, inputs, apply, remove) {
      const popup = el('dialog','te-dialog')
      const form = el('form')
      const error = el('div','te-error')
      error.setAttribute('role','alert')
      form.append(el('h3','',heading))
      const fields = inputs.map(({label,value,type = 'text',max,required}) => {
        const wrapper = el('label','',label)
        const input = el('input')
        input.type = type
        input.required = !!required
        input.value = value
        if (type === 'number') {
          input.min = '1'
          input.max = String(max)
        }
        wrapper.append(input)
        form.append(wrapper)
        return input
      })
      const actions = el('div','te-actions')
      const cancel = el('button','', '取消')
      cancel.type = 'button'
      cancel.onclick = () => popup.close()
      if (remove) {
        const unlink = el('button','', '移除链接')
        unlink.type = 'button'
        unlink.onclick = () => { popup.close(); remove() }
        actions.append(unlink)
      }
      actions.append(cancel,el('button','te-apply','确定'))
      form.append(error,actions)
      popup.append(form)
      root.append(popup)
      popup.setAttribute('aria-label',heading)
      popup.onclose = () => {
        popup.remove()
        if (active()) focus()
      }
      form.onsubmit = event => {
        event.preventDefault()
        const submit = apply(...fields.map(input => input.value.trim()))
        if (typeof submit === 'string') {
          error.textContent = submit
          return
        }
        popup.close()
        submit()
      }
      // Keep document-level navigation shortcuts out of the modal fields.
      popup.onkeydown = event => event.stopPropagation()
      popup.showModal()
      fields[0].focus()
      fields[0].select()
    }
    function link(anchor = near('a')) {
      const title = anchor?.textContent || range?.toString() || ''
      const href = anchor?.getAttribute('href') || urlOf(title)
      if (anchor) selectNode(anchor, false)
      dialog('链接', [
        {label:'网址或邮件地址',value:href,required:true},
        {label:'显示文字',value:title}
      ], (address, label) => {
        const url = urlOf(address)
        if (!url) return '请输入以 https://、http:// 或 mailto: 开头的地址。'
        return () => insert('<a href="' + escape(url) + '" rel="noopener noreferrer">' + escape(label || url) + '</a>')
      }, anchor ? () => { selectNode(anchor); exec('unlink') } : null)
    }
    function table() {
      dialog('插入表格',[
        {label:'行数（含表头）',type:'number',value:'3',max:60,required:true},
        {label:'列数',type:'number',value:'3',max:10,required:true}
      ], (height,width) => () => {
        const row = tag => '<tr>' + ('<' + tag + '><br></' + tag + '>').repeat(Number(width)) + '</tr>'
        const fragment = '<table data-new="1"><thead>' + row('th') + '</thead><tbody>' +
          row('td').repeat(Number(height)-1) + '</tbody></table><p><br></p>'
        insert(fragment)
        const created = body.querySelector('table[data-new]')
        if (created) {
          created.removeAttribute('data-new')
          selectStart(created.querySelector('th'))
        }
      })
    }
    function image(file) {
      if (!file || !active()) return
      if (!/^image\/(?:png|jpeg|webp|gif)$/i.test(file.type)) {
        announce('请选择 PNG、JPEG、WebP 或 GIF 图片。')
        return
      }
      if (file.size > 8 * 1024 * 1024) {
        announce('这张图片超过 8 MB，请先压缩。')
        return
      }
      const reader = new FileReader()
      const position = range?.cloneRange()
      reader.onerror = () => announce('图片读取失败，请重新选择。')
      reader.onload = () => {
        if (!active() || !localImage(reader.result)) return
        if (inside(position?.commonAncestorContainer)) range = position
        insert('<img src="' + reader.result + '" alt="' + escape(file.name || '图片') + '">')
      }
      reader.readAsDataURL(file)
    }
    function execute(id) {
      if (id === 'more') {
        expand(moreTools.hidden)
        return
      }
      expand(false)
      if (id === 'link') link()
      else if (id === 'table') table()
      else if (id === 'image') picker.click()
      else if (id === 'pre' || id === 'blockquote') chooseBlock(id)
      else if (id === 'divider') insert('<hr><p><br></p>')
      else if (id === 'highlight') {
        if (range?.collapsed || !range) {
          announce('请先选中要标记的文字。')
          return
        }
        const color = buttons.get(id).getAttribute('aria-pressed') === 'true' ? 'transparent' : '#f9e6a9'
        exec('hiliteColor',color)
      } else exec(id)
    }
    function transfer(data) {
      if (!data) return
      const files = Array.from(data.files || [])
      const source = data.getData('text/html')
      const plain = data.getData('text/plain')
      if (near('pre') && plain) exec('insertText',plain)
      else if (files.length) image(files[0])
      else if (source) insert(clean(source) || escape(plain))
      else if (plain) exec('insertText',plain)
    }
    function key(event) {
      if (!body.isContentEditable || event.isComposing || composing || event.altKey) return
      remember()
      if (event.key === 'Tab') {
        const cell = near('th,td')
        if (cell) {
          const cells = Array.from(cell.closest('table').querySelectorAll('th,td'))
          const target = cells[cells.indexOf(cell) + (event.shiftKey ? -1 : 1)]
          if (target) {
            event.preventDefault()
            selectStart(target)
          }
        } else if (near('li')) {
          event.preventDefault()
          exec(event.shiftKey ? 'outdent' : 'indent')
        } else if (near('pre')) {
          event.preventDefault()
          exec('insertText','    ')
        }
        return
      }
      if (!event.ctrlKey && !event.metaKey) return
      const letter = event.key.toLowerCase()
      const name = event.shiftKey ? {Digit7:'insertOrderedList',Digit8:'insertUnorderedList',KeyZ:'redo'}[event.code] :
        {b:'bold',u:'underline',i:'italic',k:'link',z:'undo',y:'redo'}[letter]
      if (name) {
        event.preventDefault()
        execute(name)
      } else if (/^Digit[0-3]$/.test(event.code)) {
        event.preventDefault()
        block(event.code === 'Digit0' ? 'p' : 'h' + event.code.slice(-1))
      } else if (event.key === 'Enter') {
        const current = near('table,pre,blockquote')
        if (!current) return
        event.preventDefault()
        range = document.createRange()
        range.setStartAfter(current)
        range.collapse(true)
        insert('<p><br></p>')
      }
    }

    listen(document,'selectionchange',() => {
      if (inside(document.getSelection()?.anchorNode)) save()
    })
    listen(document,'pointerdown',event => {
      if (!toolbar.contains(event.target)) expand(false)
    })
    listen(format,'change',() => block(format.value))
    listen(picker,'change',() => {
      image(picker.files?.[0])
      picker.value = ''
    })
    listen(body,'compositionstart',() => { composing = true })
    listen(body,'compositionend',() => { composing = false; changed() })
    listen(body,'input',changed)
    listen(body,'keydown',key)
    listen(body,'focus',() => {
      document.execCommand('defaultParagraphSeparator',false,'p')
      save()
    })
    listen(body,'blur',() => { composing = false; changed() })
    listen(body,'click',event => {
      const anchor = event.target.closest('a')
      if (anchor) {
        event.preventDefault()
        if(body.isContentEditable) link(anchor)
        else onReadLink(urlOf(anchor.getAttribute('href')))
      }
    })
    listen(body,'auxclick',event => event.preventDefault())
    listen(body,'paste',event => {
      event.preventDefault()
      if(!body.isContentEditable) return
      remember()
      transfer(event.clipboardData)
    })
    listen(body,'beforeinput',event => {
      if (['insertFromDrop','insertFromPaste','insertFromPasteAsQuotation'].includes(event.inputType)) event.preventDefault()
    })
    listen(body,'dragover',event => event.preventDefault())
    listen(body,'drop',event => {
      if(!body.isContentEditable) {event.preventDefault();return}
      event.preventDefault()
      event.stopPropagation()
      const at = document.caretRangeFromPoint?.(event.clientX,event.clientY)
      if (inside(at?.commonAncestorContainer)) range = at
      transfer(event.dataTransfer)
    })
    emptyState()
    return {
      element:body, focus, getHTML, bookmark, resume,
      blur() { body.blur() },
      destroy() {
        owner.abort()
        resize.disconnect()
        clearTimeout(alertTimer)
        cancelAnimationFrame(scheduled)
        root.remove()
      }
    }
  }

  // CSS Highlights use live Ranges, never <mark> nodes in the editable document.
  // Join adjacent inline spans, but do not match across paragraph and cell boundaries.
  function matches(root, term) {
    if (!root || !term) return []
    const walker = document.createTreeWalker(root,NodeFilter.SHOW_TEXT)
    const hits = [], nodes = []
    let block, content = ''
    const re = new RegExp(term.replace(/[.*+?^${}()|[\]\\]/g,'\\$&'),'giu')
    function scan() {
      let i=0, m
      re.lastIndex=0
      while (hits.length<5000 && (m=re.exec(content))) {
        const end=m.index+m[0].length
        while(nodes[i].end<=m.index) i++
        const range=document.createRange()
        range.setStart(nodes[i].node,m.index-nodes[i].start)
        while(nodes[i].end<end) i++
        range.setEnd(nodes[i].node,end-nodes[i].start)
        hits.push(range)
      }
      nodes.length=0
      content=''
    }
    for(let node; (node=walker.nextNode()) && hits.length<5000;) {
      const parent=node.parentElement.closest('p,div,li,td,th,h1,h2,h3,pre,blockquote')
      if(block!==parent||node.previousSibling?.nodeName==='BR') scan()
      block=parent
      nodes.push({node,start:content.length,end:content.length+node.length})
      content+=node.data
    }
    scan()
    return hits
  }
  globalThis.ToolboxEditor = Object.freeze({ mount, clean, text, markdown, fromMarkdown, exportHTML, matches })
})()
