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
      return {...base,text:r.text,done:r.done,doneAt:r.doneAt??null,parentId:r.parentId??null,
        categoryId:r.categoryId??null,categoryName:r.categoryName??null}
    }
    if (type === 'folders') {
      check(string(r.name) && optionalId(r.parent))
      return {...base,name:r.name,parent:r.parent ?? null}
    }
    check(optionalId(r.folder) && Array.isArray(r.history || []) && Array.isArray(r.attachments || []))
    const attachments = (r.attachments || []).map(a => {
      check(a && string(a.name) && string(a.data) && /^data:[^,]*;base64,[A-Za-z0-9+/=]*$/.test(a.data))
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
  // Only group visible rows. A hidden, completed or missing parent must never
  // make a child disappear. An iterative walk also handles malformed cycles.
  function orderedTodos(rows) {
    const ordered=[...rows].sort(byOrder)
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
  const ahead = (a,b) => Object.keys(a).some(k=>a[k] > (b[k] || 0))
  const compare = (a,b) => Number(a.deleted)-Number(b.deleted) || a.updated-b.updated ||
    (JSON.stringify(a) > JSON.stringify(b) ? 1 : -1)
  function addHistory(note,prev) {
    if (prev.title === note.title && prev.html === note.html) return
    if (!note.history.some(r=>r.title===prev.title && r.html===prev.html && r.updated===prev.updated)) {
      note.history.push(revision(prev))
    }
  }
  // Per-record version vectors separate a true offline fork from a later undo.
  // In a fork, deletion puts the note in Trash and keeps the other text in history.
  function resolve(type,left,right) {
    const a = portable(type,left), b = portable(type,right)
    const x = ahead(a.clock,b.clock), y = ahead(b.clock,a.clock)
    if (x !== y) return x ? a : b
    if (JSON.stringify(a) === JSON.stringify(b)) return a
    const [winner,other] = compare(a,b)>0 ? [a,b] : [b,a]
    for (const [actor,n] of Object.entries(other.clock)) winner.clock[actor] = Math.max(winner.clock[actor]||0,n)
    if (type === 'notes') {
      for (const r of [...other.history,other]) addHistory(winner,r)
      winner.history.sort((l,r)=>r.updated-l.updated || l.title.localeCompare(r.title))
      for (const f of other.attachments) if (!winner.attachments.some(a=>a.data===f.data && a.name===f.name)) winner.attachments.push(f)
    }
    return winner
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
          if (mine?.local) throw Error('云端存在同源的本机记录。请核对迁移范围后重试')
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
    return {state:next,summary}
  }
  globalThis.ToolboxModel = {id,blank,open,touch,byOrder,orderedTodos,project,merge,migrate,ancestors,moveFolder,addHistory}
})()
