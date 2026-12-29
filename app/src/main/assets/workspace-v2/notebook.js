// A derived index. Keys include the collection: imported folders and notes may share an id.
;(() => {
  'use strict'
  const M=globalThis.ToolboxModel
  const key=row=>('parent' in row?'f:':'n:')+row.id
  const parent=row=>'parent' in row?row.parent:row.folder
  const batch=row=>row.trashBatch || key(row)
  const field=row=>'parent' in row?'parent':'folder'
  function index(state) {
    const all=new Map(), dirs=new Map(), notes=new Map(), groups=new Map()
    const counts=new Map(), paths=new Map()
    const folders=state.folders.filter(r=>!r.deleted).sort(M.byOrder)
    const documents=state.notes.filter(r=>!r.deleted).sort(M.byOrder)
    function append(map,k,row) {
      if(!map.has(k)) map.set(k,[])
      map.get(k).push(row)
    }
    for(const rows of [state.folders,state.notes]) for(const row of rows) {
      all.set(key(row),row)
      if(row.deleted) append(groups,batch(row),row)
    }
    const dir=id=>all.get('f:'+id)
    const live=id=>id!=null && dir(id) && !dir(id).deleted
    const base=row=>live(parent(row))?parent(row):null
    for(const f of folders) append(dirs,base(f),f)
    for(const n of documents) append(notes,base(n),n)
    // Compute descendant counts once, including closed branches. No recursive call stack.
    const order=[...(dirs.get(null)||[])]
    for(let i=0;i<order.length;i++) {
      const f=order[i]
      counts.set(f.id,notes.get(f.id)?.length||0)
      for(const child of dirs.get(f.id)||[]) order.push(child)
    }
    for(let i=order.length-1;i>=0;i--) {
      const f=order[i]
      if(counts.has(f.parent)) counts.set(f.parent,counts.get(f.parent)+counts.get(f.id))
    }
    function path(id) {
      if(paths.has(id)) return paths.get(id)
      const seen=new Set(), names=[]
      for(let x=id;x!=null && dir(x) && !seen.has(x);x=dir(x).parent) {
        seen.add(x)
        names.push(dir(x).name)
      }
      const name=names.reverse().join(' / ')
      paths.set(id,name)
      return name
    }
    return {all,folders,documents,dirs,notes,groups,counts,path,base,live}
  }
  function required(idx,k) {
    const row=idx.all.get(k)
    if(!row || row.deleted) throw Error('项目已变化，请重新选择')
    return row
  }
  function roots(idx,keys) {
    const chosen=new Set(keys)
    if(!chosen.size) throw Error('请选择要整理的内容')
    return [...chosen].map(k=>required(idx,k)).filter(row=>{
      for(let id=idx.base(row);id;id=idx.base(idx.all.get('f:'+id))) {
        if(chosen.has('f:'+id)) return false
      }
      return true
    })
  }
  function collect(idx,keys) {
    const top=roots(idx,keys), rows=[...top]
    let dirs=0
    for(let i=0;i<rows.length;i++) {
      const r=rows[i]
      if(!('parent' in r)) continue
      dirs++
      for(const child of idx.dirs.get(r.id)||[]) rows.push(child)
      for(const child of idx.notes.get(r.id)||[]) rows.push(child)
    }
    return {top,rows,dirs,notes:rows.length-dirs}
  }
  const fingerprint=rows=>JSON.stringify(rows.map(r=>[key(r),parent(r),r.updated,r.clock]))
  function trash(idx,keys,expected) {
    const {rows}=collect(idx,keys)
    if(expected!==fingerprint(rows)) throw Error('目录内容已变化，请重新确认')
    const token=M.id()
    return {token,edits:rows.map(row=>[row,{deleted:true,trashBatch:token}])}
  }
  function restore(idx,token) {
    const rows=idx.groups.get(token)
    if(!rows) throw Error('这些内容已还原或已发生变化')
    const restoring=new Set(rows.filter(r=>'parent' in r).map(r=>r.id))
    let missing=false
    const edits=rows.map(row=>{
      const p=parent(row), patch={deleted:false,trashBatch:undefined}
      if(p && !restoring.has(p) && !idx.live(p)) {
        missing=true
        patch[field(row)]=null
      }
      return [row,patch]
    })
    return {edits,missing}
  }
  function move(idx,keys,destination,before=null,append=false) {
    const top=roots(idx,keys), moving=new Set(top)
    if(destination && !idx.live(destination)) throw Error('目标文件夹已不存在')
    for(let p=destination;p;p=idx.base(idx.all.get('f:'+p))) {
      if(moving.has(idx.all.get('f:'+p))) throw Error('不能移入自己或自己的子文件夹')
    }
    const edits=[]
    for(const [kind,map] of [['parent',idx.dirs],['folder',idx.notes]]) {
      const sources=top.filter(r=>kind in r)
      if(!sources.length) continue
      const peers=map.get(destination)||[]
      if(before!==null && (!peers.includes(before)||moving.has(before))) throw Error('请拖到同类项目之间')
      if(!before && !append && sources.every(r=>parent(r)===destination)) continue
      const sorted=peers.filter(r=>!moving.has(r))
      const at=before?sorted.indexOf(before):sorted.length
      const rows=sorted.slice(0,at).concat(sources,sorted.slice(at))
      rows.forEach((row,i)=>{
        const patch={}
        if(moving.has(row) && parent(row)!==destination) patch[kind]=destination
        if(row.order!==i+1) patch.order=i+1
        if(Object.keys(patch).length) edits.push([row,patch])
      })
    }
    return edits
  }
  // Save a candidate first. Preserve object identities on success so a still-mounted
  // editor, selection and undo stack continue to refer to the live record.
  async function commit(state,edits,actor,save) {
    const changed=new Map()
    for(const [row,patch] of edits) changed.set(row,M.touch({...row,...patch},actor))
    const next={...state,cloud:{...state.cloud}}
    delete next.cloud.notesVerifiedAt
    for(const type of ['folders','notes']) next[type]=state[type].map(row=>changed.get(row)||row)
    // Restoring an old folder may close a loop created by a concurrent move.
    if(edits.some(([r,p])=>'parent' in r && p.deleted===false)) {
      const normalized=M.open(next).folders
      normalized.forEach((r,i)=>{
        if(r.parent!==next.folders[i].parent) {
          const copy=M.touch({...next.folders[i],parent:r.parent},actor)
          next.folders[i]=copy
          changed.set(state.folders[i],copy)
        }
      })
    }
    if(await save(next)===false) throw Error('无法保存到本机，未更改目录')
    for(const [row,copy] of changed) Object.assign(row,copy)
    delete state.cloud.notesVerifiedAt
  }
  globalThis.ToolboxNotebook={key,parent,batch,index,collect,fingerprint,trash,restore,move,commit}
})()
