// Zero-dependency native date & time pickers (replaces the 247 KB React 19 bundle).
;(() => {
  'use strict'

  const ISO_DATE = /^(\d{4})-(\d{2})-(\d{2})$/
  const VALID_TIME = /^([01]\d|2[0-3]):([0-5]\d)$/
  const WEEKDAY_CN = ['周日', '周一', '周二', '周三', '周四', '周五', '周六']
  const CAL_HEADERS = ['一', '二', '三', '四', '五', '六', '日']
  const QUICK_TIMES = ['09:00', '12:00', '14:00', '18:00', '20:00', '22:00']
  const QUICK_MINUTES = ['00', '15', '30', '45']
  const HOURS = Array.from({ length: 24 }, (_, i) => String(i).padStart(2, '0'))
  const MINUTES = Array.from({ length: 60 }, (_, i) => String(i).padStart(2, '0'))

  const svg = (paths, size = 15, sw = 1.5) =>
    `<svg aria-hidden="true" width="${size}" height="${size}" viewBox="0 0 16 16" fill="none" stroke="currentColor" stroke-width="${sw}" stroke-linecap="round" stroke-linejoin="round">${paths}</svg>`
  const ICO_CAL = svg('<rect x="2.25" y="3.25" width="11.5" height="10.5" rx="2"/><path d="M5.25 1.75v2.5M10.75 1.75v2.5M2.25 6.5h11.5"/>')
  const ICO_CLK = svg('<circle cx="8" cy="8" r="5.75"/><path d="M8 4.75V8l2.25 1.35"/>')
  const ICO_PREV = svg('<path d="m9.75 4-4 4 4 4"/>', 14, 1.6)
  const ICO_NEXT = svg('<path d="m6.25 4 4 4-4 4"/>', 14, 1.6)
  const ICO_CLOSE = svg('<path d="m4.25 4.25 7.5 7.5m0-7.5-7.5 7.5"/>', 12, 1.75)

  function parseIsoDate(value) {
    const m = ISO_DATE.exec(String(value || ''))
    if (!m) return null
    const y = Number(m[1]), mo = Number(m[2]), d = Number(m[3])
    const dt = new Date(Date.UTC(y, mo - 1, d))
    if (dt.getUTCFullYear() !== y || dt.getUTCMonth() !== mo - 1 || dt.getUTCDate() !== d) return null
    return { year: y, month: mo, day: d }
  }

  function toIsoDate(y, m, d) {
    return `${String(y).padStart(4, '0')}-${String(m).padStart(2, '0')}-${String(d).padStart(2, '0')}`
  }

  function todayIso() {
    if (globalThis.ToolboxModel?.dayKey) return globalThis.ToolboxModel.dayKey(new Date())
    const now = new Date()
    return toIsoDate(now.getFullYear(), now.getMonth() + 1, now.getDate())
  }

  function shiftDate(iso, delta) {
    const p = parseIsoDate(iso)
    if (!p) return todayIso()
    const dt = new Date(Date.UTC(p.year, p.month - 1, p.day + delta))
    return toIsoDate(dt.getUTCFullYear(), dt.getUTCMonth() + 1, dt.getUTCDate())
  }

  function formatDateTrigger(iso, today) {
    const p = parseIsoDate(iso)
    if (!p) return null
    const weekday = WEEKDAY_CN[new Date(Date.UTC(p.year, p.month - 1, p.day)).getUTCDay()] || ''
    const tomorrow = shiftDate(today, 1)
    const tag = iso === today ? '今天' : iso === tomorrow ? '明天' : ''
    return { iso, weekday, tag }
  }

  function buildGrid(year, month) {
    const first = new Date(Date.UTC(year, month - 1, 1))
    const offset = (first.getUTCDay() + 6) % 7
    const cells = []
    for (let i = 0; i < 42; i++) {
      const dt = new Date(Date.UTC(year, month - 1, 1 - offset + i))
      const cy = dt.getUTCFullYear(), cm = dt.getUTCMonth() + 1, cd = dt.getUTCDate()
      cells.push({ iso: toIsoDate(cy, cm, cd), day: cd, inMonth: cy === year && cm === month })
    }
    return cells
  }

  function parseTimeString(raw) {
    const trimmed = String(raw || '').trim().replace(/[：.．\s]+/g, ':')
    if (!trimmed) return null
    let h, m
    if (trimmed.includes(':')) {
      const parts = trimmed.split(':')
      if (parts.length !== 2) return null
      ;[h, m] = parts
    } else if (/^\d{3,4}$/.test(trimmed)) {
      const pad = trimmed.padStart(4, '0')
      h = pad.slice(0, 2); m = pad.slice(2, 4)
    } else if (/^\d{1,2}$/.test(trimmed)) {
      h = trimmed; m = '00'
    } else return null
    if (!/^\d{1,2}$/.test(h) || !/^\d{1,2}$/.test(m)) return null
    const hn = Number(h), mn = Number(m)
    if (hn < 0 || hn > 23 || mn < 0 || mn > 59) return null
    return `${String(hn).padStart(2, '0')}:${String(mn).padStart(2, '0')}`
  }

  function isCompleteTimeDraft(raw) {
    const s = String(raw || '').trim()
    return /^\d{1,2}[:：.．\s]\d{2}$/.test(s) || /^\d{4}$/.test(s)
  }

  function nowTime() {
    const d = new Date()
    return `${String(d.getHours()).padStart(2, '0')}:${String(d.getMinutes()).padStart(2, '0')}`
  }

  function scrollCol(list, idx) {
    if (!list || idx < 0) return
    const rowH = 32
    list.scrollTop = Math.max(0, idx * rowH - list.clientHeight / 2 + rowH / 2)
  }

  // Track active popover controllers per host container for clean disposal.
  const hostState = new WeakMap()

  function closeHostPopovers(host) {
    const st = hostState.get(host)
    if (!st) return
    for (const close of [...st.closers]) close(false)
    st.closers.clear()
  }

  function openPopover({ host, anchor, minWidth, role = 'dialog', ariaLabel, cls, attr, onClose, build }) {
    closeHostPopovers(host)
    const portal = anchor.closest('dialog, [data-ui-drawer]') || document.body
    const panel = document.createElement('div')
    panel.setAttribute('data-ui-popover', '')
    if (attr) panel.setAttribute(attr, '')
    panel.setAttribute('role', role)
    panel.setAttribute('aria-label', ariaLabel)
    panel.tabIndex = -1
    panel.className = 'tp-pop ' + (cls || '')
    panel.style.cssText = 'position:fixed;top:0;left:0;visibility:hidden;z-index:60'

    let closed = false
    const ac = new AbortController()
    const { signal } = ac

    function position() {
      if (closed || !anchor.isConnected || !panel.isConnected) return
      const rect = anchor.getBoundingClientRect()
      if (!rect.width && !rect.height) return
      const margin = 8, gap = 6
      const vw = window.innerWidth, vh = window.innerHeight
      const maxW = Math.max(120, vw - margin * 2)
      const maxVH = Math.max(140, vh - margin * 2)
      const w = Math.min(Math.max(panel.offsetWidth || 0, minWidth || 0) || rect.width, maxW)
      const natH = Math.min(maxVH, Math.max(panel.scrollHeight, panel.offsetHeight) || 280)
      const below = vh - rect.bottom - margin - gap
      const above = rect.top - margin - gap
      const placeAbove = below < natH && above > below
      const rawTop = placeAbove ? rect.top - gap - natH : rect.bottom + gap
      const top = Math.max(margin, Math.min(rawTop, vh - margin - natH))
      const left = Math.max(margin, Math.min(rect.left, vw - margin - w))
      panel.style.top = Math.round(top) + 'px'
      panel.style.left = Math.round(left) + 'px'
      panel.style.maxWidth = Math.round(maxW) + 'px'
      panel.style.maxHeight = Math.round(Math.max(140, vh - top - margin)) + 'px'
      if (minWidth) panel.style.minWidth = Math.min(minWidth, maxW) + 'px'
      panel.style.visibility = 'visible'
    }

    function close(focusTrigger = false) {
      if (closed) return
      closed = true
      ac.abort()
      panel.remove()
      const st = hostState.get(host)
      st?.closers.delete(close)
      onClose?.(focusTrigger)
      if (focusTrigger) {
        requestAnimationFrame(() => {
          const btn = anchor.querySelector('button:not(:disabled)')
          btn?.focus()
        })
      }
    }

    let st = hostState.get(host)
    if (!st) { st = { closers: new Set() }; hostState.set(host, st) }
    st.closers.add(close)

    build(panel, close, position)
    portal.append(panel)
    position()
    requestAnimationFrame(() => {
      if (closed) return
      position()
      panel.focus({ preventScroll: true })
    })

    window.addEventListener('keydown', e => {
      if (e.key !== 'Escape') return
      e.preventDefault()
      e.stopPropagation()
      close(true)
    }, { capture: true, signal })

    document.addEventListener('pointerdown', e => {
      const target = e.target
      if (!(target instanceof Node)) return
      if (anchor.contains(target) || panel.contains(target)) return
      if (target instanceof HTMLDialogElement) {
        e.preventDefault()
        e.stopPropagation()
      }
      close(false)
    }, { capture: true, signal })

    window.addEventListener('scroll', e => {
      const target = e.target
      if (target instanceof Node && panel.contains(target)) return
      if (!anchor.isConnected) { close(false); return }
      const r = anchor.getBoundingClientRect()
      if (r.bottom < 0 || r.top > window.innerHeight || r.right < 0 || r.left > window.innerWidth) close(false)
      else position()
    }, { capture: true, passive: true, signal })

    window.addEventListener('resize', position, { passive: true, signal })
    return close
  }

  function createDateControl({ host, value, compact, onChange }) {
    const today = todayIso()
    const tomorrow = shiftDate(today, 1)
    const display = value ? formatDateTrigger(value, today) : null
    const wrap = document.createElement('div')
    wrap.className = 'tp-field' + (compact ? ' compact' : '')

    const trigger = document.createElement('button')
    trigger.type = 'button'
    trigger.className = 'tp-trigger'
    trigger.setAttribute('aria-haspopup', 'dialog')
    trigger.setAttribute('aria-expanded', 'false')
    trigger.setAttribute('aria-label', '安排日期')
    trigger.setAttribute('data-datepicker-trigger', '')
    if (compact && display) trigger.title = display.iso

    if (display && compact) {
      trigger.innerHTML = `<span class="tp-val">${display.tag || display.iso.slice(5)}</span><span class="tp-ico">${ICO_CAL}</span>`
    } else if (display) {
      trigger.innerHTML =
        `<span class="tp-date-full"><span class="tp-val">${display.iso}</span>` +
        `<span class="tp-wk">${display.weekday}</span>` +
        (display.tag ? `<span class="tp-tag">${display.tag}</span>` : '') +
        `</span><span class="tp-ico">${ICO_CAL}</span>`
    } else {
      trigger.innerHTML = `<span class="tp-ph">未定日期</span><span class="tp-ico">${ICO_CAL}</span>`
    }

    let closePop = null
    trigger.addEventListener('click', () => {
      if (closePop) { closePop(false); return }
      const init = parseIsoDate(value) || parseIsoDate(today)
      let viewY = init.year, viewM = init.month
      wrap.classList.add('open')
      trigger.setAttribute('aria-expanded', 'true')
      closePop = openPopover({
        host, anchor: wrap, minWidth: 272, ariaLabel: '选择日期', cls: 'tp-cal', attr: 'data-datepicker-popover',
        onClose: () => {
          closePop = null
          wrap.classList.remove('open')
          trigger.setAttribute('aria-expanded', 'false')
        },
        build: (panel, close) => {
          function paintCal() {
            const cells = buildGrid(viewY, viewM)
            panel.innerHTML =
              `<div class="tp-cal-head">` +
                `<button type="button" class="tp-nav" data-shift="-1" aria-label="上个月">${ICO_PREV}</button>` +
                `<span class="tp-month">${viewY}年 ${viewM}月</span>` +
                `<button type="button" class="tp-nav" data-shift="1" aria-label="下个月">${ICO_NEXT}</button>` +
              `</div>` +
              `<div class="tp-cal-wk">${CAL_HEADERS.map(d => `<span>${d}</span>`).join('')}</div>` +
              `<div class="tp-cal-grid">${cells.map(c => {
                const sel = c.iso === value
                const isToday = c.iso === today
                const cls = 'tp-day' + (sel ? ' sel' : '') + (!c.inMonth ? ' out' : '') + (isToday ? ' today' : '')
                return `<button type="button" class="${cls}" data-date="${c.iso}" aria-pressed="${sel}">${c.day}${isToday ? '<i class="tp-dot" aria-hidden="true"></i>' : ''}</button>`
              }).join('')}</div>` +
              `<div class="tp-cal-foot">` +
                `<button type="button" class="tp-chip${value === today ? ' sel' : ''}" data-pick="${today}">今天</button>` +
                `<button type="button" class="tp-chip${value === tomorrow ? ' sel' : ''}" data-pick="${tomorrow}">明天</button>` +
              `</div>`
          }
          paintCal()
          panel.addEventListener('click', e => {
            const nav = e.target.closest('[data-shift]')
            if (nav) {
              const dt = new Date(Date.UTC(viewY, viewM - 1 + Number(nav.dataset.shift), 1))
              viewY = dt.getUTCFullYear(); viewM = dt.getUTCMonth() + 1
              paintCal()
              return
            }
            const pick = e.target.closest('[data-date],[data-pick]')
            if (pick) {
              const next = pick.dataset.date || pick.dataset.pick
              close(true)
              onChange(next)
            }
          })
        },
      })
    })

    wrap.append(trigger)
    return wrap
  }

  function createTimeControl({ host, value, compact, clearable, onChange, onOpenChange }) {
    let current = value || ''
    const wrap = document.createElement('div')
    wrap.className = 'tp-field' + (compact ? ' compact' : '')

    const trigger = document.createElement('button')
    trigger.type = 'button'
    trigger.className = 'tp-trigger'
    trigger.setAttribute('aria-haspopup', 'dialog')
    trigger.setAttribute('aria-expanded', 'false')
    trigger.setAttribute('aria-label', '提醒时间')
    trigger.setAttribute('data-timepicker-trigger', '')

    function paintTrigger() {
      trigger.innerHTML =
        (current ? `<span class="tp-val">${current}</span>` : `<span class="tp-ph">未设置</span>`) +
        `<span class="tp-ico">${ICO_CLK}</span>`
    }
    paintTrigger()
    wrap.append(trigger)

    if (clearable && current && !compact) {
      const clr = document.createElement('button')
      clr.type = 'button'
      clr.className = 'tp-clear-x'
      clr.setAttribute('aria-label', '清除时间')
      clr.title = '清除时间'
      clr.innerHTML = ICO_CLOSE
      clr.addEventListener('click', () => {
        closeHostPopovers(host)
        current = ''
        onChange('')
      })
      wrap.append(clr)
    }

    let closePop = null
    trigger.addEventListener('click', () => {
      if (closePop) { closePop(false); return }
      let draft = current
      wrap.classList.add('open')
      trigger.setAttribute('aria-expanded', 'true')
      onOpenChange?.(true)

      closePop = openPopover({
        host, anchor: wrap, minWidth: 264, ariaLabel: '选择时间', cls: 'tp-time', attr: 'data-timepicker-popover',
        onClose: () => {
          closePop = null
          wrap.classList.remove('open')
          trigger.setAttribute('aria-expanded', 'false')
          const trimmed = draft.trim()
          if (!trimmed && clearable && current) {
            current = ''
            onChange('')
          } else {
            const parsed = parseTimeString(trimmed)
            if (parsed && parsed !== current) {
              current = parsed
              onChange(parsed)
            }
          }
          onOpenChange?.(false)
        },
        build: (panel, close) => {
          panel.innerHTML =
            `<div class="tp-time-top">` +
              `<input type="text" inputmode="numeric" class="tp-time-in" aria-label="输入时间" placeholder="HH:mm" value="${current}">` +
              `<button type="button" class="tp-mini" data-now="1">此刻</button>` +
              (clearable ? `<button type="button" class="tp-mini ghost" data-clr="1"${current ? '' : ' disabled'}>清除</button>` : '') +
            `</div>` +
            `<div class="tp-quick-grid" role="group" aria-label="常用时间">${QUICK_TIMES.map(t =>
              `<button type="button" class="tp-qtime${current === t ? ' sel' : ''}" data-quick-time="${t}" aria-pressed="${current === t}">${t}</button>`
            ).join('')}</div>` +
            `<div class="tp-cols">` +
              `<div class="tp-col"><div class="tp-col-h">时</div><div class="tp-col-list" data-time-hours>${HOURS.map(h =>
                `<button type="button" class="tp-cell" data-hour="${h}" aria-pressed="false">${h}</button>`
              ).join('')}</div></div>` +
              `<div class="tp-col"><div class="tp-col-h">分</div><div class="tp-col-list" data-time-minutes>${MINUTES.map(m =>
                `<button type="button" class="tp-cell" data-minute="${m}" aria-pressed="false">${m}</button>`
              ).join('')}</div></div>` +
            `</div>` +
            `<div class="tp-time-foot">` +
              `<div class="tp-qmins" role="group" aria-label="快捷分钟">${QUICK_MINUTES.map(m =>
                `<button type="button" class="tp-qmin" data-qmin="${m}">:${m}</button>`
              ).join('')}</div>` +
              `<button type="button" class="tp-ok" data-ok="1">确定</button>` +
            `</div>`

          const input = panel.querySelector('.tp-time-in')
          const hourList = panel.querySelector('[data-time-hours]')
          const minList = panel.querySelector('[data-time-minutes]')
          const clrBtn = panel.querySelector('[data-clr]')

          function syncActiveUI(scroll = false) {
            const m = VALID_TIME.exec(current)
            const hh = m ? m[1] : ''
            const mm = m ? m[2] : ''
            panel.querySelectorAll('[data-hour]').forEach(b => {
              const on = b.dataset.hour === hh
              b.classList.toggle('sel', on)
              b.setAttribute('aria-pressed', String(on))
            })
            panel.querySelectorAll('[data-minute]').forEach(b => {
              const on = b.dataset.minute === mm
              b.classList.toggle('sel', on)
              b.setAttribute('aria-pressed', String(on))
            })
            panel.querySelectorAll('[data-quick-time]').forEach(b => {
              const on = b.dataset.quickTime === current
              b.classList.toggle('sel', on)
              b.setAttribute('aria-pressed', String(on))
            })
            panel.querySelectorAll('[data-qmin]').forEach(b => b.classList.toggle('sel', b.dataset.qmin === mm))
            if (clrBtn) clrBtn.disabled = !current
            if (scroll) {
              scrollCol(hourList, hh ? Number(hh) : 9)
              scrollCol(minList, mm ? Number(mm) : 0)
            }
          }

          function setTime(next, scroll = false) {
            current = next
            draft = next
            input.value = next
            paintTrigger()
            syncActiveUI(scroll)
            onChange(next)
          }

          syncActiveUI(false)
          requestAnimationFrame(() => syncActiveUI(true))

          input.addEventListener('input', () => {
            draft = input.value
            const trimmed = draft.trim()
            if (!trimmed && clearable) {
              current = ''
              paintTrigger()
              syncActiveUI(false)
              onChange('')
              return
            }
            const parsed = parseTimeString(trimmed)
            if (parsed && isCompleteTimeDraft(trimmed)) {
              current = parsed
              paintTrigger()
              syncActiveUI(true)
              onChange(parsed)
            }
          })

          input.addEventListener('keydown', e => {
            if (e.key !== 'Enter') return
            e.preventDefault()
            e.stopPropagation()
            const trimmed = draft.trim()
            if (!trimmed && clearable) { setTime(''); close(true); return }
            const parsed = parseTimeString(trimmed)
            if (parsed) { setTime(parsed, true); close(true) }
            else { draft = current; input.value = current }
          })

          panel.addEventListener('click', e => {
            const btn = e.target.closest('button')
            if (!btn) return
            if (btn.dataset.now) { setTime(nowTime(), true); return }
            if (btn.dataset.clr) { setTime(''); close(true); return }
            if (btn.dataset.quickTime) { setTime(btn.dataset.quickTime, true); close(true); return }
            if (btn.dataset.hour) {
              const mm = VALID_TIME.exec(current)?.[2] || '00'
              setTime(`${btn.dataset.hour}:${mm}`, false)
              return
            }
            if (btn.dataset.minute) {
              const hh = VALID_TIME.exec(current)?.[1] || '09'
              setTime(`${hh}:${btn.dataset.minute}`, false)
              return
            }
            if (btn.dataset.qmin) {
              const hh = VALID_TIME.exec(current)?.[1] || '09'
              setTime(`${hh}:${btn.dataset.qmin}`, true)
              return
            }
            if (btn.dataset.ok) { close(true) }
          })
        },
      })
    })

    return wrap
  }

  function dispose(el) {
    if (!el) return
    closeHostPopovers(el)
    el.replaceChildren()
  }

  function controls(el, day, time, update, compact = false) {
    let curDay = day || ''
    let curTime = time || ''
    function paint() {
      closeHostPopovers(el)
      el.replaceChildren()
      el.append(createDateControl({
        host: el, value: curDay, compact,
        onChange: d => {
          curDay = d
          update(curDay, curTime)
          paint()
        },
      }))
      if (curDay) {
        el.append(createTimeControl({
          host: el, value: curTime, compact, clearable: !compact,
          onChange: t => {
            curTime = t
            update(curDay, curTime)
            if (!t && !compact) paint()
          },
        }))
      }
    }
    paint()
  }

  // Mount one lightweight row picker while editing. Commit on dismissal, not between hour/minute clicks.
  function inline(button, time, save) {
    const anchor = document.createElement('div')
    anchor.className = 'inline-clock tb-controls'
    button.after(anchor)
    Object.assign(anchor.style, {
      position: 'absolute',
      left: button.offsetLeft + 'px',
      top: button.offsetTop + 'px',
      height: button.offsetHeight + 'px',
      width: button.offsetWidth + 'px',
      opacity: '0',
      pointerEvents: 'none',
    })
    let next = time || ''
    const ctrl = createTimeControl({
      host: anchor,
      value: next,
      compact: true,
      clearable: false,
      onChange: t => { next = t },
      onOpenChange: open => {
        if (!open) {
          queueMicrotask(() => {
            dispose(anchor)
            anchor.remove()
            if (!button.isConnected) return
            if (next !== time) save(next)
          })
        }
      },
    })
    anchor.append(ctrl)
    ctrl.querySelector('button')?.click()
  }

  globalThis.ToolboxPickers = { controls, inline, dispose }
})()
