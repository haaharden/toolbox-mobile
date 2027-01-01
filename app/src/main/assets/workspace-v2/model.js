// Shared, DOM-free rules. The local envelope is never sent verbatim to Drive.
;(() => {
  'use strict'
  const keys = scope => {
    if (scope === 'todos') return ['todos']
    if (scope === 'notes') return ['folders', 'notes']
    throw Error('未知的同步范围')
  }
  const arrays = ['todos', 'folders', 'notes']
  const id = () => Array.from(crypto.getRandomValues(new Uint8Array(16)), n => n.toString(16).padStart(2, '0')).join('')
  const blank = () => ({
    schema: 2, todos: [], notes: [], folders: [], prefs: {}, cloud: {},
    migration: { manifest: [], warnings: [], reminders: [], seen: [] }
  })
  const fail = () => { throw Error('数据格式不正确，已停止合并并保留本机原件') }
  const check = x => { if (!x) fail() }
  const string = x => typeof x === 'string'
  const validId = x => string(x) && /^[A-Za-z0-9_:%.~-]{1,200}$/.test(x) &&
    !['__proto__','prototype','constructor'].includes(x)
  const time = t => Number.isSafeInteger(t) && t >= 0
  const optionalId = x => x == null || validId(x)
  const revision = r => {
    check(r && string(r.title) && string(r.html) && time(r.updated))
    return {title:r.title, html:r.html, updated:r.updated}
  }

  // Reconstruct known fields. No host preferences, machine paths or migration manifests
  // can enter the transport through an extension field on a record.
  function portable(type,r) {
    check(r && validId(r.id) && time(r.updated) && time(r.created) &&
      Number.isFinite(r.order) && typeof r.deleted === 'boolean')
    const clock = {}
    for (const [actor,n] of Object.entries(r.clock || {}).sort()) {
      check(/^[a-f0-9]{32}$/.test(actor) && time(n) && n > 0)
      clock[actor] = n
    }
    const base = {id:r.id, created:r.created, updated:r.updated, order:r.order, deleted:r.deleted, clock}
    if (type === 'todos') {
      check(string(r.text) && typeof r.done === 'boolean')
      check(optionalId(r.parentId) && (r.doneAt==null || time(r.doneAt)) &&
        (r.categoryId==null || string(r.categoryId)) && (r.categoryName==null || string(r.categoryName)))
      check(r.day==null || validDay(r.day))
      for(const flag of ['pinned','strongAlert']) check(r[flag]===undefined || typeof r[flag]==='boolean')
      check(r.time==null || (validClock(r.time) && validDay(r.day)))
      return {...base,text:r.text,done:r.done,doneAt:r.doneAt??null,parentId:r.parentId??null,
        ...(r.pinned===undefined?{}:{pinned:r.pinned}),
        ...(r.strongAlert===undefined?{}:{strongAlert:r.strongAlert}),
        ...(r.day===undefined?{}:{day:r.day}),
        ...(r.time===undefined?{}:{time:r.time}),
        ...(r.cycle===undefined?{}:{cycle:rule(r.cycle,r.day)}),
        categoryId:r.categoryId??null,categoryName:r.categoryName??null}
    }
    // A batch is opaque: never attach a path or a list of private siblings.
    if (r.deleted && r.trashBatch != null) {
      check(string(r.trashBatch) && /^[a-f0-9]{32}$/.test(r.trashBatch))
      base.trashBatch = r.trashBatch
    }
    if (type === 'folders') {
      check(string(r.name) && optionalId(r.parent))
      return {...base,name:r.name,parent:r.parent ?? null}
    }
    check(optionalId(r.folder) && Array.isArray(r.history || []) && Array.isArray(r.attachments || []))
    const attachments = (r.attachments || []).map(a => {
      check(a && string(a.name) && string(a.data) && (/^data:[^,]*;base64,[A-Za-z0-9+/=]*$/.test(a.data) || /^toolbox-local-blob:\/\/b-[a-f0-9]{64}$/.test(a.data)))
      return {name:a.name, data:a.data}
    })
    return {...base,...revision(r),folder:r.folder ?? null,history:(r.history || []).map(revision),attachments}
  }
  function records(type, rows, local) {
    const seen = new Set()
    check(Array.isArray(rows))
    return rows.map(r => {
      const copy = portable(type,r)
      check(!seen.has(copy.id))
      seen.add(copy.id)
      if (local) copy.local = r.local === true
      return copy
    })
  }
  // Keep a calendar day, never an alarm. A missing field is an older v2 record.
  const dayKey = d => [d.getFullYear(),String(d.getMonth()+1).padStart(2,'0'),String(d.getDate()).padStart(2,'0')].join('-')
  const validDay = s => typeof s==='string' && /^\d{4}-\d\d-\d\d$/.test(s) && dayKey(new Date(s+'T12:00'))===s
  function legacyDay(row) {
    if(row.planScope==='day' && validDay(row.planTarget)) return row.planTarget
    const r=row.reminder
    const at=r?.lastFiredAt ?? r?.nextAt
    if(Number.isSafeInteger(at) && Math.abs(at)<8.64e15) return dayKey(new Date(at))
    if(validDay(r?.date)) return r.date
    return row.planScope==null ? undefined : null
  }
  const validClock=s=>typeof s==='string' && /^([01]\d|2[0-3]):[0-5]\d$/.test(s)
  function nextHour(now=new Date()) {
    const at=new Date(now)
    at.setHours(at.getHours()+1,0,0,0)
    return {day:dayKey(at),time:String(at.getHours()).padStart(2,'0')+':00'}
  }
  const kinds=['daily','weekly','monthly','yearly']
  function rule(raw,day) {
    if(!raw || !kinds.includes(raw.kind) || !validDay(day)) return null
    const interval=Number.isInteger(raw.interval) && raw.interval>=1 && raw.interval<=999 ? raw.interval : 1
    const weekdays=Array.isArray(raw.weekdays)?[...new Set(raw.weekdays.filter(d=>Number.isInteger(d)&&d>=0&&d<7))].sort((a,b)=>(a+6)%7-(b+6)%7):[]
    return {kind:raw.kind,interval,weekdays:raw.kind==='weekly'?weekdays:[],anchor:validDay(raw.anchor)?raw.anchor:day}
  }
  function frequency(c) {
    if(!c) return '不重复'
    const unit={daily:'天',weekly:'周',monthly:'月',yearly:'年'}[c.kind]
    const stem='每'+(c.interval===1?'':c.interval)+unit
    if(c.kind!=='weekly' || !c.weekdays.length) return stem
    const days=c.weekdays.join('')
    if(c.interval===1 && days==='1234560') return '每天'
    if(c.interval===1 && days==='12345') return '周一至周五'
    if(c.interval===1 && days==='123456') return '周一至周六'
    return stem+(c.interval>1?'的周':'')+c.weekdays.map(d=>'日一二三四五六'[d]).join('、')
  }
  // day is the first unfinished occurrence. Keep the original anchor across short months.
  const ordinal=s=>Date.parse(s+'T00:00:00Z')/86400000
  const iso=n=>new Date(n*86400000).toISOString().slice(0,10)
  function occurrence(row,from) {
    const c=rule(row.cycle,row.day)
    if(!c) return row.day
    const start=Math.max(ordinal(row.day),ordinal(from),ordinal(c.anchor)), a=ordinal(c.anchor)
    if(!Number.isFinite(start)) return null
    let result
    if(c.kind==='daily') result=iso(a+Math.ceil((start-a)/c.interval)*c.interval)
    else if(c.kind==='weekly') {
      const weekday=new Date(a*86400000).getUTCDay()
      const monday=a-(weekday+6)%7, period=7*c.interval
      const options=c.weekdays.length?c.weekdays:[weekday]
      result=iso(Math.min(...options.map(d=>{
        const first=monday+(d+6)%7
        return first+Math.ceil((start-first)/period)*period
      })))
    } else {
      const base=new Date(a*86400000), target=new Date(start*86400000)
      const month=d=>d.getUTCFullYear()*12+d.getUTCMonth()
      const step=c.interval*(c.kind==='yearly'?12:1)
      const index=month(base)+Math.floor((month(target)-month(base))/step)*step
      const date=m=>{
        const d=new Date(base)
        d.setUTCFullYear(Math.floor(m/12),m%12+1,0)
        d.setUTCDate(Math.min(d.getUTCDate(),base.getUTCDate()))
        return d.getTime()/86400000
      }
      result=iso(date(index)<start?date(index+step):date(index))
    }
    return validDay(result)?result:null
  }
  function following(row,day) {
    return occurrence(row,iso(ordinal(day)+1))
  }
  function nextAlarm(row,now) {
    const day=occurrence(row,dayKey(new Date(now)))
    const at=d=>Date.parse(d+'T'+row.time+':00')
    if(day && at(day)>now) return at(day)
    const next=day && row.cycle && following(row,day)
    return next && at(next)>now?at(next):null
  }
  function recoverDays(state) {
    const originals=new Map()
    for(const entry of state.migration.manifest) {
      if(entry?.kind!=='todos' || !entry.target || !entry.original || entry.previous) continue
      const old=originals.get(entry.target)
      if(!old || entry.updated>old.updated) originals.set(entry.target,entry)
    }
    for(const row of state.todos) {
      const old=originals.get(row.id)
      if(row.day===undefined && old) row.day=legacyDay(old.original)
      const reminder=old?.original.reminder
      if(row.cycle===undefined && row.day && !row.done && reminder?.repeat?.kind && reminder.repeat.kind!=='none') {
        row.cycle=rule({...reminder.repeat,anchor:reminder.date},row.day)
      }
      if(row.day && row.time===undefined && validClock(reminder?.time)) {
        const at=reminder.lastFiredAt ?? reminder.nextAt
        const d=new Date(at)
        row.time=Number.isSafeInteger(at) && dayKey(d)===row.day
          ? String(d.getHours()).padStart(2,'0')+':'+String(d.getMinutes()).padStart(2,'0')
          : reminder.time
      }
      // Recover only a still-private, unedited v1 alarm. An explicit choice (including
      // false) or a newer edit always wins over the historical manifest.
      if(row.local && !row.done && !row.deleted && row.time && row.strongAlert===undefined &&
        !Object.keys(row.clock||{}).length && reminder && old.original.strongAlert===true)
        row.strongAlert=true
    }
    return state
  }
  function taskGroups(rows,done,now=new Date()) {
    const today=dayKey(now), tomorrow=new Date(now)
    tomorrow.setDate(now.getDate()+1)
    const index=new Map(rows.map(t=>[t.id,t])), groups=new Map()
    function schedule(t) {
      if(done) return t.doneAt ? dayKey(new Date(t.doneAt)) : ''
      return (t.day===undefined ? index.get(t.parentId)?.day : t.day) || ''
    }
    for(const row of rows) {
      if(row.done!==done) continue
      const day=schedule(row)
      if(!groups.has(day)) {
        const d=new Date(day+'T12:00')
        const date=day ? (day.slice(0,4)===today.slice(0,4)?'':d.getFullYear()+'年')+(d.getMonth()+1)+'月'+d.getDate()+'日' : ''
        const relative=!day ? (done?'完成时间未知':'未定日期') : day===today?'今天':day===dayKey(tomorrow)?'明天':''
        const week=day?'周'+'日一二三四五六'[d.getDay()]:''
        groups.set(day,{day,relative,date,week,items:[]})
      }
      groups.get(day).items.push(row)
    }
    // Sort only within each displayed day. Children with a different day
    // or a completed parent take their own place in that day's schedule.
    for(const group of groups.values()) {
      const depths=new Map()
      group.items=orderedTodos(group.items,bySchedule).map(row=>{
        const depth=Math.min(5,(depths.get(row.parentId)??-1)+1)
        depths.set(row.id,depth)
        return {row,depth}
      })
    }
    return [...groups.values()].sort((a,b)=>{
      if(!a.day || !b.day) return Number(!a.day)-Number(!b.day)
      return done?b.day.localeCompare(a.day):a.day.localeCompare(b.day)
    })
  }
  function taskView(rows,range,now=new Date()) {
    const today=dayKey(now)
    const visible=rows.filter(t=>!t.deleted).map(t=>
      t.cycle && !t.done?{...t,day:occurrence(t,today)}:t)
    const all=taskGroups(visible,false,now)
    const due=all.filter(g=>g.day && g.day<=today)
    const completed=taskGroups(visible,true,now)
    const count=groups=>groups.reduce((n,g)=>n+g.items.length,0)
    const finished=completed.find(g=>g.day===today)?.items.length||0
    return {active:range==='today'?due:all,done:range==='today'?completed.filter(g=>g.day===today):completed,
      today:count(due),all:count(all),finished,overdue:due.filter(g=>g.day<today).flatMap(g=>g.items.map(x=>x.row.id))}
  }
  function open(input) {
    if (input == null) return blank()
    check(input.schema === 2)
    const state = blank()
    for (const type of arrays) state[type] = records(type,input[type],true)
    for (const k of ['prefs','cloud']) if (input[k] && typeof input[k] === 'object') state[k] = {...input[k]}
    for (const k of Object.keys(state.migration)) if (Array.isArray(input.migration?.[k])) state.migration[k] = input.migration[k]
    state.migration.reviewed = input.migration?.reviewed === true
    if (!Array.isArray(state.prefs.folded)) state.prefs.folded=[]
    normalizeTree(state.folders)
    if (!state.migration.reviewed || (state.migration.manifest.length && state.todos.some(t =>
      t.day === undefined || t.cycle === undefined || t.time === undefined ||
      (t.local && !t.done && !t.deleted && t.time && t.strongAlert === undefined && !Object.keys(t.clock || {}).length)
    ))) {
      recoverDays(state)
    }
    return state
  }
  // Concurrent valid moves (A into B on one device, B into A on another)
  // can form a cycle. Promote the same member on every device without deleting
  // documents or changing a user's offline clock.
  function normalizeTree(rows) {
    const map=new Map(rows.filter(row=>!row.deleted).map(row=>[row.id,row]))
    const done=new Set()
    for(const row of map.values()) {
      const chain=[], path=new Set()
      let cursor=row
      while(cursor && !done.has(cursor.id)) {
        if(path.has(cursor.id)) {
          const loop=chain.slice(chain.indexOf(cursor.id)).sort()
          map.get(loop[0]).parent=null
          break
        }
        path.add(cursor.id)
        chain.push(cursor.id)
        cursor=map.get(cursor.parent)
      }
      for(const key of chain) done.add(key)
    }
  }
  function touch(row,actor,now=Date.now()) {
    row.updated = Math.max(now,row.updated+1)
    row.clock = {...row.clock,[actor]:(row.clock?.[actor] || 0)+1}
    return row
  }
  const byOrder = (a,b) => a.order-b.order || a.created-b.created || (a.id < b.id ? -1 : a.id === b.id ? 0 : 1)
  // A view preference must not reorder migration records or synced data.
  function bySchedule(a,b) {
    if(a.done) return (b.doneAt||0)-(a.doneAt||0) || byId(a,b)
    return Number(!!b.pinned)-Number(!!a.pinned) ||
      (a.time||'24:00').localeCompare(b.time||'24:00') ||
      b.created-a.created || byId(a,b)
  }
  // Only group visible rows. A hidden, completed or missing parent must never
  // make a child disappear. An iterative walk also handles malformed cycles.
  function orderedTodos(rows,compare=byOrder) {
    const ordered=[...rows].sort(compare)
    const ids=new Set(ordered.map(r=>r.id)), children=new Map()
    for(const r of ordered) {
      if(!ids.has(r.parentId)) continue
      if(!children.has(r.parentId)) children.set(r.parentId,[])
      children.get(r.parentId).push(r)
    }
    const visited=new Set(),result=[]
    function walk(row) {
      const stack=[row]
      while(stack.length) {
        const next=stack.pop()
        if(visited.has(next.id)) continue
        visited.add(next.id)
        result.push(next)
        const items=children.get(next.id) || []
        for(let i=items.length-1;i>=0;i--) stack.push(items[i])
      }
    }
    for(const r of ordered) if(!ids.has(r.parentId)) walk(r)
    for(const r of ordered) if(!visited.has(r.id)) walk(r)
    return result
  }
  const byId = (a,b) => a.id === b.id ? 0 : a.id < b.id ? -1 : 1
  function project(state,scope) {
    const payload = {schema:2,scope}
    for (const k of keys(scope)) payload[k] = state[k].filter(r=>!r.local).map(r=>portable(k,r)).sort(byId)
    return payload
  }
  function scopeStats(state,scope) {
    let local=0, shared=0, privateFolders=0, folders=0, hidden=0
    for(const k of keys(scope)) for(const r of state[k]) {
      if(r.deleted) {if(r.local) hidden++;continue}
      if(k==='folders') {
        if(r.local) privateFolders++
        else folders++
      } else if(r.local) local++
      else shared++
    }
    return {local,shared,privateFolders,folders,hidden}
  }
  // Completion belongs in the checklist. Only report verified shared rows here.
  function scopeSummary(state,scope,enabled,verified) {
    const {local,shared,privateFolders,folders,hidden}=scopeStats(state,scope)
    const quantity=(count,dirs)=>scope==='todos'?count+' 条待办':
      [count||!dirs?count+' 篇笔记':'',dirs?dirs+' 个文件夹':''].filter(Boolean).join('、')
    const excluded=local+privateFolders+hidden
    const restricted=[local+privateFolders?quantity(local,privateFolders):'',hidden?hidden+' 条已删除记录':''].filter(Boolean).join('、')
    const detail=!enabled?'同步已关闭':!shared && !folders?'暂无参与同步的'+(scope==='todos'?'待办':'笔记'):
      (verified?'已核对 ':'待核对 ')+quantity(shared,folders)
    return {detail,restricted,excluded,hasContent:!!(shared+folders)}
  }
  // Sharing a migration is a visibility decision, never a new edit. A stale
  // copy must not win over a completion or deletion just because it joined last.
  function includeLocal(state,scope) {
    for(const k of keys(scope)) for(const row of state[k]) if(row.local) row.local=false
    delete state.cloud[scope+'VerifiedAt']
  }
  function matchesRemote(payload,heads) {
    const fields=keys(payload.scope)
    if(!heads.length) return fields.every(k=>!payload[k].length)
    if(heads.length!==1) return false
    const [remote]=heads
    check(remote?.schema===2 && remote.scope===payload.scope)
    return fields.every(k=>JSON.stringify(payload[k])===JSON.stringify(records(k,remote[k],false).sort(byId)))
  }
  const ahead = (a,b) => Object.keys(a).some(k=>a[k] > (b[k] || 0))
  const compare = (a,b) => Number(a.deleted)-Number(b.deleted) || a.updated-b.updated ||
    (JSON.stringify(a) > JSON.stringify(b) ? 1 : -1)
  function addHistory(note,prev) {
    if (prev.title === note.title && prev.html === note.html) return
    if (!note.history.some(r=>r.title===prev.title && r.html===prev.html && r.updated===prev.updated)) {
      note.history.push(revision(prev))
      if (note.history.length > 30) note.history.splice(0, note.history.length - 30)
    }
  }
  // Per-record version vectors separate a true offline fork from a later undo.
  // In a fork, deletion puts the note in Trash and keeps the other text in history.
  function resolve(type,left,right) {
    const a = portable(type,left), b = portable(type,right)
    // Older peers omit day. Only an explicit null clears a calendar assignment.
    if(type==='todos') {
      for(const flag of ['pinned','strongAlert']) {
        if(a[flag]===undefined && b[flag]!==undefined) a[flag]=b[flag]
        if(b[flag]===undefined && a[flag]!==undefined) b[flag]=a[flag]
      }
      if(a.day===undefined && b.day!==undefined) a.day=b.day
      if(b.day===undefined && a.day!==undefined) b.day=a.day
      if(a.day && a.cycle===undefined && b.cycle!==undefined) a.cycle=b.cycle
      if(b.day && b.cycle===undefined && a.cycle!==undefined) b.cycle=a.cycle
      if(a.day && a.time===undefined && b.time!==undefined) a.time=b.time
      if(b.day && b.time===undefined && a.time!==undefined) b.time=a.time
    }
    // An old client may round-trip a tombstone without the optional field.
    // Only repair identical revisions; do not infer membership after a new edit.
    if (type!=='todos' && a.deleted && b.deleted && a.updated===b.updated &&
      JSON.stringify(a.clock)===JSON.stringify(b.clock) && (a.trashBatch || b.trashBatch)) {
      a.trashBatch ??= b.trashBatch
      b.trashBatch ??= a.trashBatch
    }
    const x = ahead(a.clock,b.clock), y = ahead(b.clock,a.clock)
    if (x !== y) return x ? a : b
    if (JSON.stringify(a) === JSON.stringify(b)) return a
    const completed = type==='todos' && !Object.keys(a.clock).length && !Object.keys(b.clock).length &&
      a.deleted===b.deleted ? Math.max(a.updated,a.doneAt||0)-Math.max(b.updated,b.doneAt||0) : 0
    const [winner,other] = (completed || compare(a,b))>0 ? [a,b] : [b,a]
    for (const [actor,n] of Object.entries(other.clock)) winner.clock[actor] = Math.max(winner.clock[actor]||0,n)
    if (type === 'notes') {
      for (const r of [...other.history,other]) addHistory(winner,r)
      winner.history.sort((l,r)=>r.updated-l.updated || l.title.localeCompare(r.title))
      for (const f of other.attachments) if (!winner.attachments.some(a=>a.data===f.data && a.name===f.name)) winner.attachments.push(f)
    }
    return winner
  }
  // Android persists new photos as local references, while the live editor still has
  // data URIs. Compare like with like before resolving revisions or checking a push.
  async function compactSavedNotes(notes) {
    const refs=new Map()
    const result=[]
    for(const note of notes) {
      if(note.local) { result.push(note);continue }
      const text=JSON.stringify(note)
      if(text.length<16384 || !text.includes('data:image/')) { result.push(note);continue }
      const images=/data:image\/(?:png|jpe?g|webp|gif);base64,[A-Za-z0-9+/]+=*/gi
      for(const [uri] of text.matchAll(images)) {
        if(uri.length<16384 || refs.has(uri)) continue
        const digest=await crypto.subtle.digest('SHA-256',new TextEncoder().encode(uri))
        const key=Array.from(new Uint8Array(digest),n=>n.toString(16).padStart(2,'0')).join('')
        refs.set(uri,'toolbox-local-blob://b-'+key)
      }
      result.push(JSON.parse(text.replace(images,uri=>refs.get(uri)||uri)))
    }
    return result
  }
  function merge(state,scope,heads) {
    check(Array.isArray(heads))
    const next = {...state}
    for (const type of keys(scope)) {
      const map = new Map(state[type].map(r=>[r.id,r]))
      for (const remote of heads) {
        check(remote?.schema===2 && remote.scope===scope)
        for (const r of records(type,remote[type],false)) {
          const mine = map.get(r.id)
          // A private legacy copy can only participate after explicit local release.
          if (mine?.local) throw Error(type==='todos'?'云端有同一条待办，请先将本机待办纳入同步':'云端有同源笔记，请先在本机数据中核对同步范围')
          map.set(r.id,mine ? resolve(type,mine,r) : r)
        }
      }
      next[type] = [...map.values()]
    }
    if(scope==='notes') {
      next.folders=next.folders.map(row=>({...row}))
      normalizeTree(next.folders)
    }
    return next
  }
  function ancestors(state,parent) {
    const chain=[], seen=new Set()
    const map=new Map(state.folders.filter(f=>!f.deleted).map(f=>[f.id,f]))
    while (parent && map.has(parent) && !seen.has(parent)) {
      seen.add(parent)
      const f=map.get(parent)
      chain.unshift(f)
      parent=f.parent
    }
    return chain
  }
  function moveFolder(state,row,parent,actor) {
    if (parent && (!state.folders.some(f=>f.id===parent && !f.deleted) ||
      ancestors(state,parent).some(f=>f.id===row.id))) throw Error('不能移入自己或自己的子文件夹')
    row.parent=parent
    touch(row,actor)
  }
  function migrate(state,source) {
    const next={...state}
    const summary={todos:0,folders:0,notes:0}
    const seen=new Set(state.migration.seen)
    const imported=new Map(), targets=new Map()
    for (const token of seen) {
      if (typeof token !== 'string' || !token.startsWith('v2|')) continue
      const split=token.lastIndexOf('|'), target=token.slice(split+1)
      if (validId(target)) imported.set(token.slice(0,split),target)
    }
    // Local change detection only. The old timestamp alone cannot distinguish a
    // repaired attachment, different offline edits, or two monthly aggregates.
    // Feed large data URIs separately to avoid copying them into the manifest.
    function fingerprint(...fields) {
      let a=2166136261, b=5381, length=0
      for (const value of fields) {
        const s=String(value)
        a=Math.imul(a ^ s.length,16777619)
        b=Math.imul(b,33) ^ s.length
        length+=s.length
        for (let i=0;i<s.length;i++) {
          const u=s.charCodeAt(i)
          a=Math.imul(a ^ u,16777619)
          b=Math.imul(b,33) ^ u
        }
      }
      return [length,a>>>0,b>>>0].map(n=>n.toString(36)).join('_')
    }
    const content=(k,r)=>k==='notes' ? fingerprint(r.title,r.html,
      ...r.history.map(h=>fingerprint(h.title,h.updated,h.html)),
      ...r.attachments.map(f=>fingerprint(f.name,f.data))) :
      k==='todos' ? fingerprint(r.text,r.done,r.doneAt,r.parentId,r.categoryId,r.categoryName,r.created,r.updated,r.order) : fingerprint(r.name,r.parent)
    const errors=manifest=>new Set((manifest||[]).filter(e=>e?.state==='error' && e.target).map(e=>e.target))
    const oldErrors=errors(state.migration.manifest), newErrors=errors(source.manifest)

    for (const k of arrays) {
      const map=new Map(state[k].map(r=>[r.id,r]))
      for (const row of records(k,source[k],true)) {
        const original=row.id
        const digest=content(k,row)
        const token=['v2',k,original,digest].join('|')
        if (imported.has(token)) {
          targets.set(original,imported.get(token))
          continue
        }
        const prev=map.get(original)
        row.local=true
        if (prev && (prev.deleted || k==='folders' || content(k,prev)===digest)) {
          // Keep local deletions, folder renames, reordering and changes of visibility.
          seen.add(token+'|'+original)
          continue
        }
        if (prev && k==='todos') {
          // Only advance an unedited private import. Keep every source revision
          // in the private manifest so older copies never clutter the checklist.
          const known=state.migration.manifest.some(e=>e?.kind==='todos' && e.target===original)
          if (known && prev.local && !Object.keys(prev.clock||{}).length &&
            Math.max(row.updated,row.doneAt||0)>Math.max(prev.updated,prev.doneAt||0)) {
            map.set(original,row)
            summary.todos++
          }
          seen.add(token+'|'+original)
          continue
        }
        if (prev && k==='notes' && prev.local) {
          const repaired=oldErrors.has(original) && !newErrors.has(original)
          const replace=!Object.keys(prev.clock||{}).length && !newErrors.has(original) &&
            (row.updated>prev.updated || (row.updated===prev.updated && repaired))
          const copy=portable(k,replace ? row : prev)
          copy.local=true
          const other=replace ? prev : row
          for (const r of [other,...other.history]) addHistory(copy,r)
          for (const f of other.attachments) if (!copy.attachments.some(a=>a.name===f.name && a.data===f.data)) copy.attachments.push(f)
          if (replace) copy.order=prev.order
          map.set(original,copy)
        } else {
          if (prev) {
            // A checklist has no history. Keep divergent text as a separate item.
            // Never introduce private content into a previously released record.
            row.id='v1_copy_'+fingerprint(k,original,digest)
            if (map.has(row.id)) row.id=id()
            row.title+='（迁移副本）'
            targets.set(original,row.id)
          }
          map.set(row.id,row)
        }
        seen.add(token+'|'+row.id)
        summary[k]++
      }
      next[k]=[...map.values()]
    }
    const distinct = rows => [...new Map(rows.map(r=>[JSON.stringify(r),r])).values()]
    const target=id=>targets.get(id)||id
    const manifest=source.manifest.map(entry=>{
      const mapped={...entry}
      if (entry.target) mapped.target=target(entry.target)
      if (Array.isArray(entry.targets)) mapped.targets=entry.targets.map(target)
      return mapped
    })
    next.migration={seen:[...seen],reviewed:true,manifest:distinct([...state.migration.manifest,...manifest]),
      warnings:source.warnings || [], reminders:distinct([...state.migration.reminders,...(source.reminders||[])])}
    return {state:recoverDays(next),summary}
  }
  globalThis.ToolboxModel = {id,blank,open,rule,frequency,occurrence,following,nextAlarm,nextHour,validClock,taskGroups,taskView,dayKey,validDay,touch,byOrder,orderedTodos,scopeStats,scopeSummary,includeLocal,matchesRemote,resolve,project,compactSavedNotes,merge,migrate,ancestors,moveFolder,addHistory}
})()
