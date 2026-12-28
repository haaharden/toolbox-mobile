// Read-only v1 importer shared by the isolated Electron renderer and Android WebView.
// No repository, cloud, reminder, or command handlers are required to read old snapshots.
;(() => {
  'use strict'

  const object = v => v !== null && typeof v === 'object' && !Array.isArray(v)
  const array = v => Array.isArray(v) ? v : []
  const text = v => typeof v === 'string' ? v : ''
  const time = n => Number.isSafeInteger(n) && n >= 0 ? n : 0
  const created = r => time(r.createdAt ?? r.capturedAt ?? r.startedAt ?? r.time ?? r.at)
  function updated(r) {
    let last = Math.max(created(r), time(r.updatedAt), time(r.contentAt), time(r.deletedAt),
      time(r.doneAt), time(r.revokedAt), time(r.confirmedAt), time(r.progressUpdatedAt), time(r.analysis?.analyzedAt))
    for (const items of [r.ideas, r.readings]) {
      for (const v of array(items)) if (object(v)) last = Math.max(last, created(v), time(v.updatedAt), time(v.deletedAt))
    }
    return last
  }
  const canonical = v => JSON.stringify(v, (_, item) => object(item) ?
    Object.fromEntries(Object.keys(item).sort().map(k => [k, item[k]])) : item)
  const cmp = (a, b) => a === b ? 0 : a < b ? -1 : 1
  const escape = v => String(v ?? '').replace(/&/g,'&amp;').replace(/</g,'&lt;').replace(/>/g,'&gt;')
    .replace(/"/g,'&quot;').replace(/'/g,'&#39;')
  const lines = v => escape(v).replace(/\r\n?|\n/g,'<br>')
  const p = v => text(v).trim() ? '<p>' + lines(v) + '</p>' : ''
  const heading = v => '<h2>' + escape(v) + '</h2>'
  const field = (label, value) => value == null || value === '' ? '' :
    '<p><strong>' + escape(label) + '</strong>　' + lines(value) + '</p>'
  const list = values => values.length ? '<ul>' + values.map(v => '<li>' + lines(v) + '</li>').join('') + '</ul>' : ''
  const section = (h, body) => body ? heading(h) + body : ''
  const pick = (o, keys) => Object.fromEntries(keys.split(' ').filter(k => o[k] != null).map(k => [k, o[k]]))
  const label = (labels, key) => Object.hasOwn(labels, key) ? labels[key] : text(key)
  const titleOf = v => text(v).trim().split(/\r?\n/, 1)[0].slice(0, 60)
  const meals = { breakfast:'早餐', lunch:'午餐', dinner:'晚餐', snack:'加餐' }
  const ranks = ['规划', '思考', '随记', '回顾', '文章', 'SIBO', '历史归档', '待整理']
  const imageName = /^[a-f0-9]{64}\.(jpg|jpeg|png|webp|gif)$/
  const clock = ms => time(ms) && ms < 8640000000000000 - 28800000 ?
    new Date(ms + 28800000).toISOString().slice(0,16).replace('T',' ') : ''
  function dayOf(row) {
    const key = text(row.dateKey || row.occurredAt || row.dayKey || row.day).slice(0,10)
    if (/^\d{4}-\d{2}-\d{2}$/.test(key) && Number.isFinite(Date.parse(key))) return key
    return clock(created(row) || updated(row)).slice(0,10)
  }
  const byMonth = (path, date) => date ? [...path, date.slice(0,4), date.slice(5,7) + ' 月'] : [...path, '日期不详']
  const encode = str => {
    const bytes = new TextEncoder().encode(str)
    const chunks = []
    for (let i = 0; i < bytes.length; i += 12288) chunks.push(btoa(String.fromCharCode(...bytes.subarray(i, i + 12288))))
    return chunks.join('')
  }
  const attachment = (name, value) => ({ name, data:'data:application/json;base64,' + encode(JSON.stringify(value, null, 2)) })

  // Stable IDs across platforms, regardless of file names, locale, clock, and import order.
  // Large source keys are exceptional. Reject them instead of truncating and merging strangers.
  function key(kind, id) {
    const value = 'v1_' + kind + '_' + encode(JSON.stringify(id)).replace(/\+/g,'-').replace(/\//g,'_').replace(/=+$/,'')
    if (value.length > 200) throw Error('原记录标识过长')
    return value
  }
  const base = (id, row, order = 0) => ({ id, created:created(row), updated:updated(row), order, local:true, deleted:false })
  const paths = {
    'todos.json':'todos', 'data.json':'todos', 'sync-data.json':'todos', 'thoughts.json':'thoughts',
    'journals.json':'journals', 'rewards.json':'rewards', 'focus.json':'focus', 'articles/articles.json':'articles',
    'meals/meals.json':'meals', 'symptoms/symptoms.json':'symptoms', 'diet/diet-guide.json':'diet'
  }
  const schema = {
    todos:['categories','todos','completions','habits','plans','memos'], thoughts:['thoughts'],
    journals:['entries','reflectionTopics','dailyCheckins'], rewards:['rules','rewards','ledger'],
    articles:['articles','commands','links','progresses'], focus:['sessions','days','reviews'],
    diet:['recipes','items','manuals','notices','checks'], meals:['records'], symptoms:['records']
  }
  const sourceKey = (kind, row) => {
    if (kind === 'days') return text(row.day)
    if (kind === 'progresses') return text(row.articleId)
    if (kind === 'checks') return row.noticeId && row.dateKey ? JSON.stringify([row.noticeId, row.dateKey, row.meal || '']) : ''
    return text(row.id)
  }
  const rank = row => [row.nowPlacement, row.laterPlacement].find(v => v?.active !== false && Number.isSafeInteger(v?.sortOrder))?.sortOrder
    ?? (Number.isSafeInteger(row.sortOrder) ? row.sortOrder : Number.MAX_SAFE_INTEGER)
  const orderBy = (a, b) => rank(a.row) - rank(b.row) || created(b.row) - created(a.row) || cmp(a.id, b.id)

  // Native readers supply a snapshot by allow-listed relative name and resolve paired writes in memory.
  // Also accept a v1 Drive envelope from an offline export. No network requests originate here.
  function collect(files, result) {
    const groups = new Map()
    function fail(file, kind, id, why) {
      result.manifest.push({ file, kind, id, updated:0, state:'error' })
      result.warnings.push(file + ' / ' + kind + ' ' + id + '　' + why)
    }
    function readDocument(file, type, data) {
      if (type === 'focus' && object(data?.data)) data = data.data // Android FocusBook
      if (!object(data) || !Object.hasOwn(schema, type) || (data.version !== undefined &&
          (!Number.isInteger(data.version) || data.version < 1 || data.version > (type === 'todos' ? 6 : 1)))) {
        fail(file, type, '', '无法读取旧版文档或版本不受支持')
        return
      }
      for (const name of schema[type]) {
        const kind = name === 'records' ? type : name
        if (data[name] === undefined) continue
        if (!Array.isArray(data[name])) { fail(file, kind, '', '记录列表损坏'); continue }
        data[name].forEach((row, index) => {
          const id = object(row) && sourceKey(kind, row)
          if (!id || !id.trim()) return fail(file, kind, '#' + index, '缺少原记录标识')
          add(file, kind, id, row, index)
        })
      }
      if (type === 'todos' && data.stageFocus) {
        const r = data.stageFocus
        if (text(r.text).trim() || array(r.guardrails).length) add(file, 'stageFocus', 'stage', r, 0)
      }
      if (type === 'journals' && text(data.reflectionReminderTime)) {
        result.reminders.push({ kind:'reflection', text:'每日反思', time:data.reflectionReminderTime })
      }
    }
    function add(file, kind, id, row, index) {
      const entry = { file, kind, id, index, updated:updated(row), state:row.deletedAt == null ? 'archived' : 'deleted' }
      if (['todos','categories','completions'].includes(kind)) entry.original=JSON.parse(JSON.stringify(row))
      if (kind==='todos') entry.updated=Math.max(created(row),time(row.updatedAt),time(row.doneAt),time(row.deletedAt))
      result.manifest.push(entry)
      if (!groups.has(kind)) groups.set(kind, new Map())
      const map = groups.get(kind)
      if (!map.has(id)) map.set(id, [])
      map.get(id).push({ row, kind, id, entry })
    }
    for (const [file, raw] of Object.entries(files)) {
      let value = raw
      try { if (typeof value === 'string') value = JSON.parse(value) }
      catch { fail(file, 'file', '', 'JSON 无法解析'); continue }
      if (value?.v === 1 && value.scope && object(value.data)) {
        if (value.scope === 'todo' || value.scope === 'habits') {
          const types = value.scope === 'todo' ? ['todos','thoughts','rewards'] : ['todos','journals']
          for (const type of types) if (Object.hasOwn(value.data, type)) readDocument(file, type, value.data[type])
        } else readDocument(file, value.scope, value.data)
      } else if (Object.hasOwn(paths, file)) readDocument(file, paths[file], value)
      else if (file === 'focus-ai.json' && Array.isArray(value)) {
        // Unprocessed external requests stay in the original snapshot. Their content is never executed.
        value.forEach((v,i) => result.manifest.push({ file, kind:'queue', id:text(v?.id) || '#' + i, updated:0, state:'archived' }))
      } else fail(file, 'file', '', '未识别的旧版文件，保留原件')
    }
    function rows(kind) {
      const live = []
      for (const batch of groups.get(kind)?.values() || []) {
        batch.sort((a,b) => b.entry.updated - a.entry.updated ||
          Number(b.row.deletedAt != null) - Number(a.row.deletedAt != null) ||
          (kind==='todos' ? cmp(canonical(b.row),canonical(a.row)) : 0) || cmp(a.entry.file, b.entry.file))
        const best = batch[0]
        // A tombstone must never appear in the editor, even when another file includes a stale copy.
        if (best.row.deletedAt != null) {
          for (const item of batch) item.entry.state = 'deleted'
          continue
        }
        if (kind==='todos') {
          // Older snapshots and concurrent branches are evidence, never additional tasks.
          const copies=[]
          for (const other of batch.slice(1)) {
            if (other.row.deletedAt != null) continue
            copies.push(other.entry)
            if (canonical(best.row)!==canonical(other.row)) {
              other.entry.previous=true
              if (best.entry.updated===other.entry.updated &&
                (best.row.text!==other.row.text || !!best.row.done!==!!other.row.done))
                result.warnings.push('同一待办存在并行修改，原文均已留在迁移清单 '+best.id)
            }
          }
          live.push({...best,copies,variant:0})
          continue
        }
        const variants = new Map()
        for (const item of batch) {
          if (item.row.deletedAt != null) continue
          const signature = batch.length > 1 ? canonical(item.row) : ''
          if (variants.has(signature)) { variants.get(signature).copies.push(item.entry); continue }
          const unique = { ...item, copies:[], variant:variants.size }
          variants.set(signature, unique)
          live.push(unique)
          if (unique.variant) result.warnings.push(item.entry.file + '　' + kind + ' ' + item.id + ' 有不同版本，已分开保留')
        }
      }
      return live
    }
    return Object.fromEntries([...groups.keys()].map(kind => [kind, rows(kind)]))
  }

  const markdown = value => globalThis.ToolboxEditor?.fromMarkdown?.(text(value)) ?? p(value)
  async function loadImage(path, readFile, sha) {
    const uri = await readFile(path)
    if (typeof uri !== 'string' || !/^data:image\/(jpeg|png|webp|gif);base64,[A-Za-z0-9+/]+=*$/.test(uri))
      throw Error('图片无法读取')
    const raw = atob(uri.slice(uri.indexOf(',') + 1))
    const bytes = new Uint8Array(raw.length)
    for (let i = 0; i < raw.length; i++) bytes[i] = raw.charCodeAt(i)
    if (!bytes.length) throw Error('图片为空')
    if (sha) {
      if (!globalThis.crypto?.subtle) throw Error('无法校验附件摘要')
      const digest = new Uint8Array(await globalThis.crypto.subtle.digest('SHA-256', bytes))
      if (Array.from(digest, b => b.toString(16).padStart(2, '0')).join('') !== sha) throw Error('图片摘要不匹配')
    }
    if (globalThis.createImageBitmap) {
      const bitmap = await globalThis.createImageBitmap(new Blob([bytes]))
      bitmap.close()
    }
    return uri
  }
  const figure = (uri, alt) => '<figure><img src="' + uri + '" alt="' + escape(alt) + '"></figure>'
  function table(headers, rows) {
    const body = rows.map(row => '<tr>' + row.map(v => '<td>' + lines(v ?? '—') + '</td>').join('') + '</tr>').join('')
    return '<table><thead><tr>' + headers.map(h => '<th>' + escape(h) + '</th>').join('') +
      '</tr></thead><tbody>' + body + '</tbody></table>'
  }
  const safety = { safe:'耐受', caution:'谨慎', avoid:'避免', pending:'待确认' }
  function foodText(r) {
    const extra = object(r.extra) ? r.extra : {}
    const parts = array(extra.parts).filter(object).map(t =>
      [t.name, t.amount, t.optional && '可选', t.substitute && '替代'].filter(Boolean).join('　'))
    return p(extra.intro) + p(extra.groupNote) + field('分类',r.category || extra.group) +
      field('餐别',array(r.mealTags).map(k => label(meals,k)).join('、')) + field('份量',extra.servings) +
      field('记录',label(safety, extra.pending ? 'pending' : r.safety)) + field('用量',r.safeAmount || r.safePortion) +
      field('反应',r.reaction) + field('敏感度',label({ low:'低', medium:'中', high:'高' },r.severity)) +
      field('搭配',extra.pairing) + field('用法',extra.usage) + section('食材',list(array(r.ingredients))) +
      section('调味料',list(array(r.seasonings))) + section('用量明细',list(parts)) + section('做法',p(r.steps)) +
      field('替换', extra.replacement) + field('提示',extra.tip) + p(r.note)
  }

  // Freeze the former schedule order just once. The v2 app never evaluates timers.
  // See plugins/todo/src/domain/taskSchedule.ts (sortTasks, taskDay).
  function sortLegacyTasks(items, byId) {
    const formatters = new Map()
    const parts = (at,zone) => {
      if (!formatters.has(zone)) formatters.set(zone,new Intl.DateTimeFormat('sv-SE',{
        year:'numeric',month:'2-digit',day:'2-digit',hour:'2-digit',minute:'2-digit',hourCycle:'h23',timeZone:zone
      }))
      const d = Object.fromEntries(formatters.get(zone).formatToParts(at).map(x=>[x.type,x.value]))
      return d.year+'-'+d.month+'-'+d.day+'T'+d.hour+':'+d.minute+':00Z'
    }
    function when(reminder) {
      if (!reminder) return null
      const epoch=reminder.lastFiredAt ?? reminder.nextAt
      if (Number.isSafeInteger(epoch) && Math.abs(epoch)<8.64e15) return epoch
      const wall=Date.parse(reminder.date+'T'+reminder.time+':00Z')
      if (!Number.isFinite(wall)) return null
      try {
        const clock = ms => Date.parse(parts(ms,reminder.timeZone || 'Asia/Shanghai'))
        const choices = [-1,0,1].map(n => {
          const instant = wall + n*86400000
          return wall + instant - clock(instant)
        }).sort((a,b)=>a-b)
        return choices.find(t=>clock(t)===wall) ?? choices.find(t=>clock(t)>wall) ?? null
      } catch { return null }
    }
    const dates=new Map()
    for (const {row} of items) {
      const at=when(row.reminder)
      const day=row.planScope==='day' && /^\d{4}-\d\d-\d\d$/.test(row.planTarget)
        ? row.planTarget : at==null ? null : parts(at).slice(0,10)
      dates.set(row.id,{at,day})
    }
    const manual=[],auto=[]
    for (const item of items) {
      const r=item.row, {at,day}=dates.get(r.id)
      const inherited=r.planScope==null && byId.has(r.parentId) ? dates.get(r.parentId)?.day : null
      const target=Number.isInteger(r.sortOrder) ? manual : auto
      target.push({item, day:day ?? inherited ?? '9999', at:at ?? Infinity, untimed:Number(!r.reminder),
        clock:at==null ? text(r.reminder?.time) : ''})
    }
    const compare=(a,b)=>cmp(a.day,b.day) || a.untimed-b.untimed || cmp(a.at,b.at) ||
      cmp(a.clock,b.clock) || created(b.item.row)-created(a.item.row) || cmp(a.item.id,b.item.id)
    manual.sort((a,b)=>a.item.row.sortOrder-b.item.row.sortOrder || compare(a,b))
    auto.sort(compare)
    const sorted=[]
    let cursor=0
    for (const row of manual) {
      while (cursor<auto.length && compare(auto[cursor],row)<0) sorted.push(auto[cursor++].item)
      sorted.push(row.item)
    }
    while (cursor<auto.length) sorted.push(auto[cursor++].item)
    return sorted
  }
  async function convert(files, readFile) {
    if (!object(files)) throw TypeError('缺少旧版数据清单')
    const result = { todos:[], folders:[], notes:[], manifest:[], warnings:[], reminders:[] }
    const groups = collect(files, result)
    const rows = kind => groups[kind] || []
    const lookup = kind => new Map(rows(kind).filter(item => !item.variant).map(item => [item.id, item.row]))
    const folders = new Map()
    const problem = (item, why) => {
      item.entry.state = 'error'
      result.warnings.push(item.entry.file + ' / ' + item.kind + ' ' + item.id + '　' + why)
    }
    const mark = (item, target, state = 'mapped') => {
      if (item.entry.state !== 'error') item.entry.state = state
      if (target && item.entry.target && target !== item.entry.target) {
        item.entry.targets ??= [item.entry.target]
        if (!item.entry.targets.includes(target)) item.entry.targets.push(target)
      } else if (target) item.entry.target = target
      for (const copy of item.copies || []) {
        copy.state = item.entry.state
        if (target) copy.target = item.entry.target
        if (item.entry.targets) copy.targets = item.entry.targets
      }
    }
    function folder(path) {
      if (!path.length) return null
      const id = key('folder', path)
      if (!folders.has(id)) {
        const parent = folder(path.slice(0,-1))
        const name = path[path.length-1]
        const order = path.length === 1 ? ranks.indexOf(name) : result.folders.length + ranks.length
        const f = { ...base(id, {}, order), name, parent }
        folders.set(id, f)
        result.folders.push(f)
      }
      return id
    }
    function identity(item) {
      return key(item.kind, item.variant ? [item.id,item.variant] : item.id)
    }
    function note(item, path, title, html, { history = [], attachments = [], order = result.notes.length } = {}) {
      const id = identity(item)
      if (!text(title).trim() && !html && !attachments.length) {
        problem(item, '标题和正文均为空，保留原件')
        return
      }
      result.notes.push({ ...base(id, item.row, order), folder:folder(path),
        title:(text(title).trim() || '未命名笔记') + (item.variant ? '（不同版本）' : ''), html, history, attachments })
      mark(item, id)
      return id
    }
    async function each(kind, handler, compare) {
      const batch = rows(kind)
      if (compare) batch.sort(compare)
      for (const item of batch) {
        try { await handler(item.row, item) }
        catch (err) { problem(item, err instanceof Error ? err.message : '记录格式异常') }
      }
    }
    const archives = new Map()
    function archive(item, category, fields, day = dayOf(item.row)) {
      const year = day.slice(0,4) || '日期不详'
      const name = year + ' · ' + category
      if (!archives.has(name)) archives.set(name, { year, entries:[] })
      archives.get(name).entries.push({ item, fields })
    }
    function subEntry(item, kind, sub, id, target) {
      const entry = { file:item.entry.file, kind, parent:item.id, id:text(sub?.id) || id,
        updated:object(sub) ? updated(sub) : 0, state:sub?.deletedAt == null ? 'mapped' : 'deleted', target }
      result.manifest.push(entry)
      return entry
    }
    async function image(item, path, hash) {
      const entry = subEntry(item,'image',{},path,identity(item))
      try { return await loadImage(path,readFile,hash) }
      catch (err) {
        entry.state = 'error'
        problem(item, '附件缺失或校验失败，保留原件 ' + path)
        return ''
      }
    }

    // One active identity per source task. Other revisions remain in the private
    // audit, including all removed fields. No title prefixes or suffixes.
    const tasks = lookup('todos')
    const plans = lookup('plans')
    const categoryById = lookup('categories')
    const safe = id => /^[A-Za-z0-9_:%.~-]{1,200}$/.test(id) && !['__proto__','prototype','constructor'].includes(id)
    const assigned = new Set([...tasks.keys()].filter(safe))
    const taskIds = new Map()
    for (const raw of [...tasks.keys()].sort()) {
      let mapped=raw
      if (!safe(raw)) {
        const bytes=new TextEncoder().encode(raw)
        if (globalThis.crypto?.subtle) {
          const digest=await globalThis.crypto.subtle.digest('SHA-256',bytes)
          mapped='v1_task_'+Array.from(new Uint8Array(digest),x=>x.toString(16).padStart(2,'0')).join('')
        } else mapped=key('todos',raw)
        while (assigned.has(mapped)) mapped+='_'
        assigned.add(mapped)
      }
      taskIds.set(raw,mapped)
    }
    groups.todos = sortLegacyTasks(rows('todos'),tasks)
    await each('todos', (r, item) => {
      if (typeof r.text!=='string') return problem(item,'待办原文无法读取，保留原件')
      const id = taskIds.get(r.id)
      const task = { ...base(id,r,result.todos.length), updated:time(r.updatedAt ?? r.createdAt),
        text:r.text, done:r.done === true, doneAt:r.doneAt == null ? null : time(r.doneAt),
        parentId:taskIds.get(r.parentId) ?? (safe(text(r.parentId)) ? r.parentId : null),
        categoryId:text(r.categoryId) || null, categoryName:categoryById.get(r.categoryId)?.name ?? null }
      result.todos.push(task)
      if (object(r.reminder)) {
        const reminder = pick(r.reminder,'date time timeZone nextAt lastFiredAt')
        if (object(r.reminder.repeat)) reminder.repeat = pick(r.reminder.repeat,'kind interval weekdays')
        item.entry.reminder = reminder
        if (!task.done || (reminder.repeat?.kind && reminder.repeat.kind !== 'none'))
          result.reminders.push({ kind:'todo', id:r.id, text:task.text, ...reminder })
      }
      mark(item,id)
      if (text(r.nextStep).trim()) {
        const step = { ...item, kind:'nextStep' }
        note(step, ['随记'], '下一步 · ' + titleOf(r.text), p(r.nextStep))
      }
    })
    if (globalThis.ToolboxModel?.orderedTodos) {
      result.todos=globalThis.ToolboxModel.orderedTodos(result.todos)
      result.todos.forEach((row,i)=>{row.order=i})
    }

    await each('memos', (r,item) => {
      if (!text(r.content).trim()) return problem(item,'随记内容为空')
      note(item, r.archived ? ['随记','已归档'] : ['随记'], titleOf(r.content), p(r.content))
    })
    await each('stageFocus', (r,item) => note(item,['规划'],'阶段重点',p(r.text) + list(array(r.guardrails))))
    function reading(r) {
      return p(r.summary) + p(r.detail) + field('下一步',r.next) +
        field('原关联',array(r.links).map(id => tasks.get(id)?.text || id).join('、'))
    }
    function writing(r, item) {
      const plan = item.kind === 'plans'
      const title = text(r.title).trim() || titleOf(r.note || r.content) || (plan ? '未命名规划' : '未命名思考')
      const id = identity(item)
      let body = p(plan ? r.note : r.content)
      if (plan) {
        const parents = new Set([r.parentId, r.nowPlacement?.parentId, r.laterPlacement?.parentId]
          .filter(v => v && v !== r.id).map(v => plans.get(v)?.title || v))
        const status = r.done ? '已完成' : label({ completed:'已完成', archived:'已归档', idea:'构思', active:'进行中' }, r.status)
        body += field('上级规划',[...parents].join('、')) + field('原状态', status) + field('周期',r.periodKey) +
          field('进度',Number.isFinite(r.manualProgress) ? r.manualProgress + '%' : '')
        const milestones = []
        for (const v of array(r.milestones).filter(object)) {
          subEntry(item,'milestone',v,String(milestones.length),id)
          if (v.deletedAt == null) milestones.push((v.done ? '✓ ' : '○ ') + text(v.title))
        }
        body += section('里程碑',list(milestones))
      } else {
        const ideas = []
        for (const v of array(r.ideas).filter(object).sort((a,b) => created(a)-created(b) || cmp(a.id,b.id))) {
          subEntry(item,'idea',v,String(ideas.length),id)
          if (v.deletedAt == null && text(v.content).trim()) ideas.push(field(clock(created(v)) || '补充',v.content))
        }
        body += section('补充想法',ideas.join(''))
      }
      const revisions = array(r.readings).filter(object).sort((a,b) => time(b.at)-time(a.at) || cmp(b.id,a.id))
      const history = []
      for (const v of revisions) {
        const entry = subEntry(item,'reading',v,String(history.length),id)
        if (v.restoreOf) entry.restoreOf = text(v.restoreOf)
        if (v.deletedAt != null) continue
        history.push({ title, html:v.restoreOf === '@original' ? body : reading(v), updated:time(v.at) })
      }
      if (history.length) {
        history.push({ title, html:body, updated:time(r.contentAt ?? r.updatedAt ?? r.createdAt) })
        if (history[0].html && history[0].html !== body) body = history[0].html + section('原文',body)
      }
      note(item,[plan ? '规划' : '思考'],title,body,{ history })
    }
    await each('plans',writing,orderBy)
    await each('thoughts',writing)

    const topics = lookup('reflectionTopics')
    await each('reflectionTopics',(r,item) => {
      if (text(r.prompt).trim()) note(item,['回顾','反思主题'],r.name,p(r.prompt))
      else archive(item,'反思主题',pick(r,'id name archived'))
    })
    await each('entries',(r,item) => {
      if (r.id.startsWith('daily-thought:') && /^(yes|no|draft|skip)$/.test(r.content))
        return archive(item,'思考记录',pick(r,'id dateKey content'))
      const day = dayOf(r)
      const topic = topics.get(r.topicId)
      const title = text(r.title).trim() || text(topic?.name).trim() || titleOf(r.content) || '回顾'
      const html = p(r.content) + field('明天的一件事',r.tomorrowOneThing) +
        field('心情',label({ fulfilled:'充实', calm:'平静', happy:'开心', tired:'疲惫', lost:'迷茫' },r.mood)) +
        field('精力',r.energyLevel)
      if (!html && !text(r.title).trim()) return problem(item,'回顾正文为空')
      note(item,byMonth(['回顾'],day),[day, title].filter(Boolean).join(' · '),html)
    })
    await each('reviews',(r,item) => {
      const day = text(r.id).split(':')[1] || dayOf(r)
      note(item,byMonth(['回顾'],day),day + (r.id.startsWith('weekly:') ? ' · 专注周回顾' : ' · 专注回顾'),
        p(r.summary) + list(array(r.suggestions)))
    })

    function monthly(kind, title, headers, values) {
      const groups = new Map()
      for (const item of rows(kind)) {
        const month = dayOf(item.row).slice(0,7) || '日期不详'
        if (!groups.has(month)) groups.set(month,[])
        groups.get(month).push(item)
      }
      for (const [month, items] of groups) {
        items.sort((a,b) => cmp(a.row.occurredAt || dayOf(a.row), b.row.occurredAt || dayOf(b.row)) || cmp(a.id,b.id))
        const latest = items.reduce((n,v) => Math.max(v.entry.updated,n),0)
        const row = { createdAt:created(items[0].row), updatedAt:latest }
        const group = { row, kind, id:month, entry:{} }
        const path = ['SIBO',title]
        const id = note(group,path,month + ' · ' + title,table(headers,items.map(v => values(v.row))))
        for (const item of items) mark(item,id)
      }
    }
    monthly('dailyCheckins','运动与观察',['日期','口气程度','有氧（分）','无氧（分）','力量','运动项目','状态'],
      r => [dayOf(r),r.breathSeverity,r.aerobicMinutes,r.anaerobicMinutes,r.strengthDone == null ? null :
        r.strengthDone ? '是' : '否',r.exerciseItems,r.completedAt == null ? '草稿' : '完成'])
    monthly('symptoms','症状',['时间','症状','程度','备注'],
      r => [text(r.occurredAt).replace('T',' '),array(r.labels).join('、'),r.severity,r.note])
    await each('recipes',(r,item) => note(item,['SIBO','食谱'],r.name,foodText(r)))
    await each('items',(r,item) => note(item,['SIBO','饮食手册',label({
      ingredient:'食材',seasoning:'调味料',minefield:'注意事项'
    },r.kind) || '其他'],r.name,foodText(r)))
    await each('manuals',(r,item) => note(item,['SIBO','饮食手册'],r.title,markdown(r.markdown)))
    await each('notices',(r,item) => note(item,['SIBO','注意事项'],titleOf(r.text),p(r.text) + field('分类',r.category)))
    await each('meals',async (r,item) => {
      const day = dayOf(r)
      const meal = label(meals,r.mealType) || '饮食'
      const filename = text(r.localImageName) || (r.hash ? r.hash + '.jpg' : '')
      let html = p(r.note)
      if (filename && (!/^[a-zA-Z0-9_-]+\.jpg$/.test(filename) || (!r.localImageName && !imageName.test(filename)))) {
        problem(item,'餐照文件名无效')
      } else if (filename) {
        const path = (r.localImageName ? 'meals/images/' : 'meals/') + filename
        const data = await image(item,path,r.hash || (imageName.test(filename) ? filename.slice(0,64) : ''))
        html += data ? figure(data,meal) : p('旧版餐照尚未找到')
      } else if (!text(r.fileStem).startsWith('card-')) problem(item,'缺少餐照索引')
      const a = r.analysis
      if (object(a)) html += section(a.confirmed ? '原分析' : '原分析（未确认）',p(a.summary) +
        list(array(a.foods)) + field('原风险标记',a.riskLevel) + p(a.siboNotes) + markdown(a.detailMarkdown))
      note(item,byMonth(['SIBO','饮食记录'],day),[day,meal].filter(Boolean).join(' · '),html)
    })

    const progresses = lookup('progresses')
    const articleTargets = new Map()
    const links = new Map()
    for (const item of rows('links')) {
      const r = item.row
      const article = r.fromKind === 'article' ? r.fromId : r.toKind === 'article' ? r.toId : null
      if (!article || !text(r.note).trim()) continue
      if (!links.has(article)) links.set(article,[])
      links.get(article).push(item)
    }
    await each('articles',async (r,item) => {
      const original = text(r.contentMarkdown)
      const translation = text(r.contentMarkdownZh)
      const title = text(r.titleZh) || text(r.title) || text(r.source) || '未命名文章'
      const progress = progresses.get(r.id)
      const fraction = progress?.progress ?? r.readProgress
      const history = []
      const assets = new Set(array(r.assets))
      const source = [original,translation].filter(Boolean).join('\n\n')
      const ref = /article-asset:\/\/([a-f0-9]{64}\.(?:jpg|jpeg|png|webp|gif))\b/g
      for (const match of source.matchAll(ref)) assets.add(match[1])
      if (source) history.push({ title, html:'<pre>' + escape(source) + '</pre>', updated:updated(r) })
      let html = field('来源',r.source) + field('原文链接',r.sourceUrl)
      if (r.title && r.titleZh && !translation) html += field('原题',r.title)
      if (Number.isFinite(fraction) && fraction > 0) html += field('原阅读进度',Math.round(10000*fraction)/100 + '%')
      else if (r.read) html += p('已读')
      html += field('阅读位置',progress?.anchor)
      let body = translation, originalText = original
      const figures = []
      for (const name of assets) {
        if (typeof name !== 'string' || !imageName.test(name)) {
          problem(item,'文章配图标识无效')
          continue
        }
        const data = await image(item,'articles/' + name,name.slice(0,64))
        if (!data) continue
        const ref = '](article-asset://' + name + ')'
        if (globalThis.ToolboxEditor?.fromMarkdown && body.includes(ref))
          body = body.replace(ref, '](' + data + ')')
        else if (globalThis.ToolboxEditor?.fromMarkdown && originalText.includes(ref))
          originalText = originalText.replace(ref, '](' + data + ')')
        figures.push({data,name})
      }
      if (body) html += markdown(body)
      if (originalText) html += (body ? heading(text(r.title) || '原文') : '') + markdown(originalText)
      if (!source.trim()) {
        html += p('旧记录未包含正文')
        if (!text(r.sourceUrl)) problem(item,'文章缺少正文和原文链接')
      }
      const annotations = links.get(r.id) || []
      html += section('批注',list(annotations.map(v => v.row.note)))
      for (const {data,name} of figures) if (!html.includes('src="' + data + '"')) html += figure(data,name)
      const id = note(item,['文章'],title,html,{ history })
      if (!item.variant) {
        articleTargets.set(r.id,id)
        for (const v of annotations) mark(v,id)
      }
    })
    for (const item of rows('progresses')) {
      const id = articleTargets.get(item.id)
      if (id) mark(item,id)
      else archive(item,'阅读位置',pick(item.row,'articleId progress anchor updatedAt'))
    }
    for (const item of rows('links')) if (!item.entry.target)
      archive(item,'关联批注',pick(item.row,'id fromId fromKind toId toKind rel note'))

    // Inert annual archives allow later audit, without copying rules, commands, paths or device settings.
    await each('habits',(r,item) => {
      if (!r.archived && text(r.reminderTime)) result.reminders.push({ kind:'habit', id:r.id, text:r.name, time:r.reminderTime })
      const years = new Map()
      for (const d of array(r.completedDates).filter(v => /^\d{4}-\d{2}-\d{2}$/.test(v))) {
        if (!years.has(d.slice(0,4))) years.set(d.slice(0,4),[])
        years.get(d.slice(0,4)).push(d)
      }
      if (!years.size) years.set(dayOf(r).slice(0,4),[])
      for (const [year,dates] of years) archive(item,'习惯',{ id:r.id, name:r.name, completedDates:dates },year)
    })
    const categories = {
      days:['使用记录','day screenSec funSec unlocks giveUps longestSec focusOpens bedtimeMet'],
      sessions:['专注','id kind startedAt endedAt minutes'],
      ledger:['积分流水','id kind pointsDelta title detail dayKey createdAt revokedAt'],
      completions:['待办完成记录','id todoId text time zone revokedAt'],
      checks:['饮食手册确认记录','noticeId dateKey meal confirmedAt'],
      categories:['旧版分类','id name']
    }
    for (const [kind,[name,fields]] of Object.entries(categories))
      for (const item of rows(kind)) archive(item,name,pick(item.row,fields))
    for (const item of rows('rewards')) {
      const r = item.row
      if (text(r.content).trim() || text(r.note).trim()) archive(item,'兑换记录',pick(r,'id name note content'))
    }
    for (const [name,group] of archives) {
      const entries = group.entries
      const row = {
        updatedAt:entries.reduce((v,e) => Math.max(v,e.item.entry.updated),0),
        createdAt:entries.reduce((v,e) => Math.min(v,created(e.item.row)),Infinity)
      }
      const doc = { kind:'archive', id:name, row, entry:{} }
      const path = ['历史归档',group.year]
      const id = note(doc,path,name,p(entries.length + ' 条历史记录，原始明细见附件。'),
        { attachments:[attachment(name + '.json',entries.map(e => e.fields))] })
      for (const { item } of entries) mark(item,id,'archived')
    }
    return result
  }

  globalThis.ToolboxMigration = Object.freeze({ convert })
})()
