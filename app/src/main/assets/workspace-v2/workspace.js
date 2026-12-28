// Desktop and Android both run this offline app against a narrowly scoped host.
;(() => {
  'use strict'
  const $ = id => document.getElementById(id)
  const M = globalThis.ToolboxModel, E = globalThis.ToolboxEditor
  const actor = M.id()
  const call = (method,payload={}) => window.toolbox.invoke(method,payload)
  const paths = {
    plus:'M12 5v14M5 12h14', down:'M6 9l6 6 6-6', next:'M9 6l6 6-6 6',
    tick:'M4 12l5 5L20 6', square:'M7 3h10a4 4 0 0 1 4 4v10a4 4 0 0 1-4 4H7a4 4 0 0 1-4-4V7a4 4 0 0 1 4-4z',
    enter:'M20 6v9H5m5-5-5 5 5 5', close:'M6 6l12 12M6 18 18 6', maximize:'M5 5h14v14H5z',
    minimize:'M5 12h14', grip:'M9 5h.1M9 12h.1M9 19h.1M15 5h.1M15 12h.1M15 19h.1',
    settings:'M3 7h6m5 0h7M3 17h10m5 0h3M9 7a2.5 2.5 0 1 0 5 0 2.5 2.5 0 1 0-5 0M13 17a2.5 2.5 0 1 0 5 0 2.5 2.5 0 1 0-5 0',
    note:'M5 3h14v18H5zM9 3v18M12 8h4M12 12h3', write:'M12 4H5a2 2 0 0 0-2 2v13a2 2 0 0 0 2 2h13a2 2 0 0 0 2-2v-7M10 11 18 3l3 3-8 8-4 1z',
    folder:'M3 5h7l2 2h9v12H3z',import:'M12 3v12M7 10l5 5 5-5M4 15v5h16v-5',
    trash:'M4 6h16M9 6V3h6v3M6 6l1 15h10l1-15M10 10v7M14 10v7',
    search:'M17 10a7 7 0 1 1-14 0 7 7 0 0 1 14 0M15 15l6 6',
    more:'M5 12h.1M12 12h.1M19 12h.1', panel:'M3 4h18v16H3zM10 4v16',
    history:'M3 11a9 9 0 1 1 2 7M3 4v7h6M12 7v6l4 2', up:'M6 15l6-6 6 6',
    back:'M20 12H4m6-6-6 6 6 6', type:'M2 19 8 5l6 14M5 14h6M16 11q5-3 5 2v6m0-5q-7-1-5 4 2 2 5-1'
  }
  paths.checked=paths.square+'M7 12l3 3 7-7'
  paths.folderPlus=paths.folder+'M12 10v6M9 13h6'
  const icon=(name,size=18)=>'<svg aria-hidden="true" width="'+size+'" height="'+size+'" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="'+(['grip','more'].includes(name)?3:1.7)+'" stroke-linecap="round" stroke-linejoin="round"><path d="'+paths[name]+'"/></svg>'
  const esc=s=>String(s??'').replaceAll('&','&amp;').replaceAll('<','&lt;').replaceAll('>','&gt;').replaceAll('"','&quot;')
  const btn=(act,label,i='',value='',cls='')=>'<button type="button" data-act="'+act+'" data-value="'+esc(value)+'" aria-label="'+esc(label)+'" title="'+esc(label)+'" class="'+cls+'">'+(i?icon(i):esc(label))+'</button>'
  const choice=(act,label,i='',value='',cls='')=>'<button class="choice '+cls+'" data-act="'+act+'" data-value="'+esc(value)+'">'+(i?icon(i):'')+'<span>'+esc(label)+'</span></button>'
  const date=t=>new Date(t).toLocaleString('zh-CN',{year:'numeric',month:'numeric',day:'numeric',hour:'2-digit',minute:'2-digit'})
  const live=rows=>rows.filter(r=>!r.deleted).sort(M.byOrder)
  const mobile=matchMedia('(max-width:720px), (hover:none)')
  const systemDark=matchMedia('(prefers-color-scheme:dark)')
  const dialog=$('dialog')
  let db,host={},mode,folder,selected,editor,undo,toastTimer,saveTimer,syncTimer
  let syncBusy=false, imported=null, version=0, persisted=0, pending=null, syncError='', saveError=''
  let baseRevision=null, firstEdit=0, frozen=false, reading=false
  const current=()=>db.notes.find(n=>n.id===selected)
  const currentFolder=()=>db.folders.find(f=>f.id===folder && !f.deleted)
  const touch=row=>M.touch(row,actor)
  const activeScope=s=>Boolean(host.account && db.cloud.account===host.account && db.cloud[s]===true)
  const newRow=rows=>({id:M.id(),created:Date.now(),updated:Date.now(),order:rows.reduce((max,r)=>Math.max(max,r.order),0)+1,deleted:false})
  function toast(text,action) {
    clearTimeout(toastTimer)
    undo=action
    $('toast').innerHTML=esc(text)+(action?btn('undo','撤销'):'')
    $('toast').hidden=false
    toastTimer=setTimeout(()=>{$('toast').hidden=true;undo=null},action?6500:3400)
  }
  function modal(title,html) {
    dialog.innerHTML='<div class="row"><h2 id="modal-title">'+esc(title)+'</h2><div class="fill"></div>'+btn('cancel','关闭','close')+'</div>'+html
    if(!dialog.open) dialog.showModal()
    dialog.scrollTop=0
  }
  function fail(e) {
    const message=e?.message || String(e)
    modal('操作未完成','<p>'+esc(message)+'</p>'+btn('cancel','知道了','','','primary'))
  }
  const run=fn=>Promise.resolve().then(fn).catch(fail)
  function status() {
    $('status').textContent=saveError?'保存失败':syncError?'同步暂停':persisted<version?'保存中…':syncBusy?'正在同步…':''
    $('status').title=saveError || syncError
  }
  function change(data=true) {
    version++
    clearTimeout(saveTimer)
    saveTimer=setTimeout(()=>flush().catch(fail),250)
    if (data) scheduleSync()
  }
  function remember() {
    if(!db) return
    Object.assign(db.prefs,{mode,folder,selected,draft:$('capture').value})
    if(mode==='notes') db.prefs.scroll=$('paper').scrollTop
    else db.prefs.top=$('todos').scrollTop
  }
  async function flush() {
    clearTimeout(saveTimer)
    if(!db || frozen) return
    if(pending) { await pending; if(persisted<version) return flush(); return }
    if(persisted===version) return
    remember()
    const v=version
    pending=call('save',{state:db}).then(result=>{
      if(result===false) throw Error('无法保存到本机')
      persisted=v
      saveError=''
    }).catch(e=>{saveError=e?.message||String(e);throw e}).finally(()=>{pending=null;status()})
    await pending
    if(persisted<version) await flush()
  }
  function theme() {
    const p=db.prefs, root=document.documentElement
    root.dataset.theme=p.theme==='dark' || (p.theme!=='light' && systemDark.matches)?'dark':'light'
    root.style.setProperty('--body-size',([15,17,19,21].includes(p.size)?p.size:17)+'px')
    root.style.setProperty('--body-font',p.serif?'var(--serif)':'var(--sans)')
    root.style.setProperty('--measure',p.wide?'940px':'720px')
    root.style.setProperty('--leading',p.loose?'2.1':'1.85')
  }
  function fit(el) {
    if(!el?.offsetWidth) return
    el.style.height='auto'
    el.style.height=el.scrollHeight+'px'
  }
  function fitAll(){document.querySelectorAll('.task textarea,#title').forEach(fit)}
  function renderTasks() {
    const rows=M.orderedTodos(live(db.todos))
    const index=new Map(rows.map(r=>[r.id,r]))
    function nesting(row) {
      const path=new Set([row.id])
      let parent=index.get(row.parentId)
      while(parent && parent.done===row.done && !path.has(parent.id)) {
        path.add(parent.id)
        parent=index.get(parent.parentId)
      }
      return Math.min(5,path.size-1)*16
    }
    for(const done of [false,true]) {
      const list=rows.filter(r=>r.done===done)
      $(done?'done':'active').innerHTML=list.map(t=>'<div class="task" data-key="'+t.id+'" style="margin-left:'+nesting(t)+'px" title="'+esc(t.categoryName||'')+'">'+
        (!done?btn('grip','拖动排序，或按 Alt 加方向键','grip',t.id,'handle'):'')+
        btn('toggle',done?'恢复待办':'完成待办',done?'checked':'square',t.id)+
        '<textarea rows="1" aria-label="编辑待办" data-task="'+t.id+'" enterkeyhint="done">'+esc(t.text)+'</textarea>'+
        btn('erase','删除待办','trash',t.id)+'</div>').join('')
      if(done) {
        $('completed').hidden=!list.length
        $('completed').querySelector('summary').innerHTML=icon('next',15)+'已完成 '+list.length
      } else $('count').textContent=list.length || ''
    }
    fitAll()
  }
  function reorder(rows,key,target) {
    const idx=rows.findIndex(t=>t.id===key)
    if(idx<0 || target<0 || target>=rows.length || idx===target) return
    rows.splice(target,0,rows.splice(idx,1)[0])
    rows.forEach((r,i)=>{ if(r.order!==i+1){r.order=i+1;touch(r)} })
    change()
    if(mode==='todos') renderTasks()
    else renderLibrary()
  }
  function toggleRail(shown) { $('notes').classList.toggle('shown',shown); fitAll() }
  function menu(open) {
    $('switch').hidden=!open
    $('brand').setAttribute('aria-expanded',String(open))
    if(open) $('switch').innerHTML=['todos','notes'].map((k,i)=>
      '<button role="menuitemradio" aria-checked="'+(mode===k)+'" data-act="'+k+'">'+icon(i?'note':'checked')+(i?'笔记':'待办')+'<span class="fill"></span>'+
      (mode===k?icon('tick',16):host.platform==='windows'?'<kbd>Alt + '+(i+1)+'</kbd>':'')+'</button>').join('')
  }
  function switchMode(next) {
    menu(false)
    if(next===mode) return
    if(mode==='notes') db.prefs.scroll=$('paper').scrollTop
    if(mode==='todos') db.prefs.top=$('todos').scrollTop
    mode=next
    $('todos').hidden=mode!=='todos'
    $('notes').hidden=mode!=='notes'
    if(mode==='notes') {
      if(!$('page').childElementCount) renderNote()
      renderLibrary()
      $('paper').scrollTop=db.prefs.scroll || 0
    } else {
      renderTasks()
      $('todos').scrollTop=db.prefs.top || 0
    }
    fitAll()
    change(false)
    run(flush)
  }
  const plainCache=new WeakMap()
  function plain(n) {
    const cached=plainCache.get(n)
    if(cached?.html===n.html) return cached.value
    const value=E.text(n.html).replace(/\s+/g,' ').trim()
    plainCache.set(n,{value,html:n.html})
    return value
  }
  const label=n=>n.title.trim() || plain(n).slice(0,42) || '无标题笔记'
  const path=id=>M.ancestors(db,id).map(f=>f.name).join(' / ')
  function visibleNotes() {
    const search=$('query').value.trim().toLowerCase()
    const rows=db.notes.filter(n=>Boolean(n.deleted)===(folder===':trash'))
    if(search) return rows.filter(n=>(n.title+' '+plain(n)+' '+path(n.folder)).toLowerCase().includes(search)).sort((a,b)=>b.updated-a.updated)
    if(currentFolder()) return rows.filter(n=>n.folder===folder).sort(M.byOrder)
    return rows.sort((a,b)=>b.updated-a.updated)
  }
  function renderLibrary() {
    const folders=live(db.folders), visited=new Set(), folded=new Set(db.prefs.folded||[])
    const node=(parent,level)=>{
      let html=''
      for(const f of folders.filter(f=>f.parent===parent || (!parent && !folders.some(p=>p.id===f.parent)))) {
        if(visited.has(f.id)) continue
        visited.add(f.id)
        const sub=folders.some(c=>c.parent===f.id), closed=folded.has(f.id)
        html+='<div class="folder-row '+(f.id===folder?'current':'')+'" style="padding-left:'+Math.min(72,level*14)+'px">'+
          (sub?btn('fold',closed?'展开':'折叠',closed?'next':'down',f.id):'<span style="width:24px"></span>')+
          '<button class="nav" data-act="pick" data-value="'+f.id+'">'+icon('folder',17)+'<span>'+esc(f.name)+'</span></button>'+
          btn('manage','管理文件夹','more',f.id)+'</div>'
        if(!closed) html+=node(f.id,level+1)
      }
      return html
    }
    $('filters').innerHTML='<button class="nav '+(folder===':all'?'current':'')+'" data-act="all">'+icon('note',17)+'全部笔记</button>'
    $('tree').innerHTML=node(null,0)
    $('trash').classList.toggle('current',folder===':trash')
    const rows=visibleNotes()
    const name=$('query').value.trim()?'搜索结果':currentFolder()?.name || (folder===':trash'?'回收站':'最近编辑')
    $('list-heading').innerHTML='<span class="clip">'+esc(name)+'</span><span class="fill"></span>'+rows.length
    const listScroll=$('documents').scrollTop
    $('documents').innerHTML=rows.map(n=>'<button class="doc '+(selected===n.id?'current':'')+'" data-act="open" data-value="'+n.id+'" draggable="'+Boolean(currentFolder()&&!$('query').value)+'"><b>'+esc(label(n))+'</b><small>'+esc(plain(n).slice(0,80)||date(n.updated))+'</small></button>').join('') || '<div class="quiet">'+($('query').value?'没有匹配的笔记':'暂无笔记')+'</div>'
    $('documents').scrollTop=listScroll
  }
  function revise(n,edit) {
    if(!baseRevision || Date.now()-firstEdit>60000) {
      baseRevision={title:n.title,html:n.html,updated:n.updated}
      firstEdit=Date.now()
    }
    Object.assign(n,edit)
    if(baseRevision.title || baseRevision.html) M.addHistory(n,baseRevision)
    touch(n)
    change()
    clearTimeout(revise.timer)
    revise.timer=setTimeout(renderLibrary,125)
  }
  function renderNote() {
    editor?.destroy()
    editor=null
    baseRevision=null
    const n=current()
    $('trail').innerHTML=btn('rail','笔记目录','panel')+'<span class="clip">'+esc((n?path(n.folder):path(folder)) || '笔记')+'</span>'+
      (n && !n.deleted ? btn('type','阅读与排版','type')+btn('more','笔记操作','more'):'')+
      (n?.deleted?btn('undelete','恢复笔记','back'):'')+btn('new','新建笔记','write')
    const page=$('page')
    page.innerHTML=''
    if(!n) {
      page.innerHTML='<div class="empty">'+icon('note',40)+'<h2>'+(folder===':trash'?'回收站为空':'从这里开始写')+'</h2>'+
        (folder===':trash'?'':btn('new','新建笔记','','','primary')+' '+btn('import','导入文件'))+'</div>'
    } else if(n.deleted) {
      page.innerHTML='<h1>'+esc(label(n))+'</h1><div>'+E.clean(n.html)+'</div>'+btn('undelete','恢复这篇笔记','','','primary')
    } else {
      page.innerHTML='<textarea id="title" aria-label="笔记标题" placeholder="标题" rows="1"></textarea><div class="editor-host"></div><div id="files"></div>'
      $('title').value=n.title
      $('title').oninput=()=>{fit($('title'));revise(n,{title:$('title').value})}
      $('title').onkeydown=e=>{if(e.key==='Enter' && !e.isComposing){e.preventDefault();editor.focus()}}
      editor=E.mount(page.querySelector('.editor-host'),{html:n.html,placeholder:'写点什么…',onChange:html=>{
        if(n===current() && !frozen && html!==n.html) revise(n,{html})
      }})
      $('files').innerHTML=(n.attachments||[]).map((f,i)=>choice('attachment',f.name,'import',i)).join('')
      fit($('title'))
    }
    $('paper').scrollTop=0
  }
  function select(id,closeDrawer=true) {
    selected=id
    if(closeDrawer && mobile.matches) toggleRail(false)
    renderNote()
    renderLibrary()
    change(false)
  }
  function pick(id) {
    folder=id
    $('query').value=''
    select(visibleNotes()[0]?.id,false)
    $('documents').scrollTop=0
  }
  function newNote(title='',html='') {
    if(folder===':trash') folder=':all'
    $('query').value=''
    const f=currentFolder()
    const n=touch({...newRow(db.notes),folder:f?.id||null,title,html,history:[],attachments:[],local:!!f?.local})
    db.notes.push(n)
    select(n.id)
    $('documents').querySelector('.current')?.scrollIntoView({block:'nearest'})
    change()
    if(!title && !html) $('title').focus()
  }
  function manage(id) {
    const f=db.folders.find(r=>r.id===id)
    modal(f?.name || '新建文件夹','<h3>名称</h3><input aria-label="文件夹名称" id="name" maxlength="160" placeholder="文件夹名称" value="'+esc(f?.name)+'">'+
      '<h3>上级文件夹</h3>'+folderPicker(f?.parent??(f?null:currentFolder()?.id),id)+
      '<div class="actions">'+(f?btn('removeFolder','删除空文件夹','',id,'danger'):'')+'<div class="fill"></div>'+btn('saveFolder',f?'保存':'新建','',id,'primary')+'</div>')
    $('name').select()
    $('name').onkeydown=e=>{if(e.key==='Enter'&&!e.isComposing) dialog.querySelector('[data-act=saveFolder]').click()}
  }
  function folderPicker(value,exclude) {
    return '<select aria-label="选择文件夹" id="parent"><option value="">顶层</option>'+
      live(db.folders).filter(f=>!exclude || !M.ancestors(db,f.id).some(r=>r.id===exclude)).map(f=>
        '<option value="'+f.id+'" '+(value===f.id?'selected':'')+'>'+esc(path(f.id))+'</option>').join('')+'</select>'
  }
  function more() {
    const n=current(), list=visibleNotes(), idx=list.indexOf(n)
    const ordered=currentFolder() && !$('query').value
    modal(label(n),'<p class="quiet">'+esc(date(n.updated))+(n.local?'　仅留在本机':'')+'</p>'+
      choice('move','移动到文件夹','folder')+choice('history','历史版本（'+n.history.length+'）','history')+
      (ordered && idx>0?choice('earlier','上移一篇','up'):'')+(ordered && idx>=0 && idx<list.length-1?choice('later','下移一篇','down'):'')+
      choice('md','导出 Markdown','import')+choice('html','导出 HTML','import')+
      (n.local?choice('shareNote','允许这篇笔记参与同步','tick'):'')+
      choice('delete','移至回收站','trash','','danger'))
  }
  function typeset() {
    modal('阅读与排版','<h3>字号</h3><div class="row">'+[15,17,19,21].map(x=>btn('size',x+' px','',x,(db.prefs.size||17)===x?'primary':'')).join('')+'</div>'+
      checkbox('serif','宋体正文',db.prefs.serif)+checkbox('loose','宽松行距',db.prefs.loose)+checkbox('wide','加宽版心',db.prefs.wide))
  }
  function checkbox(key,text,value,disabled=false) {
    return '<label>'+esc(text)+'<input type="checkbox" data-option="'+key+'" '+(value?'checked':'')+(disabled?' disabled':'')+'></label>'
  }
  function settings() {
    const account=host.account
    modal('设置','<h3>外观</h3><div class="row">'+['system','light','dark'].map((k,i)=>
      btn('theme',['跟随系统','浅色','深色'][i],'',k,(db.prefs.theme||'system')===k?'primary':'')).join('')+'</div>'+
      '<h3>Google Drive</h3>'+(account?
        '<p class="quiet">'+esc(host.email || '已连接')+'　核对码 '+esc(account.slice(0,10))+'</p>'+
        checkbox('todos','同步待办',activeScope('todos'),syncBusy)+checkbox('notes','同步笔记',activeScope('notes'),syncBusy)+
        '<p class="quiet">只合并已开启的栏目。迁入的旧记录默认仅留在本机。</p>'+
        (syncError?'<p class="danger">'+esc(syncError)+'</p>':'')+
        '<div class="row">'+btn('sync',syncBusy?'同步中…':'立即同步')+btn('logout','断开账号')+'</div>':
        choice('login','连接 Google Drive'))+
      '<h3>本机数据</h3>'+(saveError?'<p class="danger">'+esc(saveError)+'</p>':'')+
      choice('migration','整理旧版记录','folder')+choice('backup','导出完整备份','import')+choice('restore','从备份恢复','history')+
      '<h3>Toolbox '+esc(host.version)+'</h3>'+choice('updates','检查更新'))
  }
  function scheduleSync(ms=2800) {
    clearTimeout(syncTimer)
    if(activeScope('todos') || activeScope('notes')) syncTimer=setTimeout(()=>run(()=>sync(false)),ms)
  }
  async function sync(manual) {
    if(syncBusy || frozen || reading) {
      if(!manual) scheduleSync(3500)
      return
    }
    if(!manual && (dialog.open || document.hidden)) {
      if(!document.hidden) scheduleSync(8000)
      return
    }
    const scopes=['todos','notes'].filter(activeScope)
    if(!scopes.length) {
      if(manual) toast('请先选择同步栏目')
      return
    }
    syncBusy=true
    const errors=[]
    status()
    try {
      for(const scope of scopes) {
        try {
          await flush()
          const request={scope,account:host.account}
          const heads=await call('pull',request)
          if(!activeScope(scope) || host.account!==request.account || frozen) return
          // Keep editing uninterrupted while the network is in flight.
          if(dialog.open) {scheduleSync(8000);return}
          const before=M.project(db,scope)
          const next=M.merge(db,scope,heads)
          const projected=M.project(next,scope)
          const json=JSON.stringify(projected)
          if(json!==JSON.stringify(before)) {
            // Never recreate the active input while the user types or composes.
            // A purely local change can still be published with the caret in place.
            if(document.activeElement?.closest(scope==='notes'?'#page':'.task')) {
              scheduleSync(8000)
              continue
            }
            const top=$('paper').scrollTop
            db=next
            change(false)
            if(scope==='notes') {
              if(folder!==':trash' && current()?.deleted) selected=null
              renderLibrary()
              renderNote()
              $('paper').scrollTop=top
            } else renderTasks()
            await flush()
          }
          if((heads.length!==1 || JSON.stringify(heads[0])!==json) &&
            (heads.length || (projected.todos?.length || projected.notes?.length || projected.folders?.length)))
            await call('push',{...request,state:projected})
        } catch(e) {errors.push((scope==='todos'?'待办':'笔记')+' · '+(e?.message || e))}
      }
      syncError=errors.join('。')
      if(manual) { if(syncError) throw Error(syncError); toast('同步完成') }
    } finally {
      syncBusy=false
      status()
      if(dialog.open && dialog.querySelector('[data-act=logout]')) settings()
    }
  }
  const oldGroups={todo:'待办、规划与思考',habits:'习惯与回顾',articles:'文章',meals:'餐照',diet:'饮食手册',symptoms:'症状记录',focus:'专注历史'}
  function chooseCloud() {
    modal('读取旧版 Google Drive','<p class="quiet">核对码 '+esc(host.account.slice(0,10))+'。仅读取你勾选的旧分组，与本机旧文件一起核对。不会写回旧版、开启同步或执行旧指令。</p>'+
      Object.entries(oldGroups).map(([key,text])=>checkbox('v1-'+key,text,false)).join('')+
      '<div class="actions">'+btn('cancel','取消')+btn('readCloud','开始核对','','','primary')+'</div>')
    dialog.querySelector('[data-act=readCloud]').disabled=true
  }
  async function preview(automatic=false,scopes=[]) {
    if(reading) return
    reading=true
    try { await prepareImport(automatic,scopes) } finally { reading=false }
  }
  async function prepareImport(automatic,scopes) {
    if(syncBusy) throw Error('正在同步，请稍后再整理旧记录')
    if(!automatic) modal('整理旧版记录','<p>正在核对'+(scopes.length?'旧版云端和':'')+'本机旧文件…</p>')
    const files=await call('legacy')
    if(scopes.length) {
      const cloudFiles=await call('legacyCloud',{account:host.account,scopes})
      for(const [name,doc] of Object.entries(cloudFiles)) {
        if(!name.startsWith('Toolbox-v1-') || !scopes.includes(doc?.scope)) throw Error('云端旧文件与所选分组不符')
        files[name]=doc
      }
    }
    const data=await ToolboxMigration.convert(files,path=>call('legacyFile',{path}))
    imported=data
    const {summary,state}=M.migrate(db,data)
    const count=summary.notes+summary.todos+summary.folders
    if(automatic) {
      if(!data.warnings.length && !data.manifest.some(r=>r.state==='error')) {
        const next=M.open(state)
        await call('save',{state:next})
        imported=null
        db=next
        if(count) toast('已保留旧资料并迁入 '+summary.todos+' 项待办、'+summary.notes+' 篇笔记')
        return
      }
      if(host.platform==='android') await call('migrationReview',{warnings:data.warnings.length,records:data.manifest.length})
    }
    if(!automatic && !dialog.open) return
    const local=db.todos.concat(db.folders,db.notes).filter(r=>r.local).length
    modal('整理旧版记录','<p>'+(scopes.length?'本机与旧云端合计可导入 ':'本机可导入 ')+summary.todos+' 项待办、'+summary.notes+' 篇笔记和 '+summary.folders+' 个文件夹。</p>'+
      '<p class="quiet">保留旧文件。导入后，原来遮挡的内容将可见。新记录先留在本机，提醒与重复规则停止执行。</p>'+
      (data.reminders.length?'<details><summary>查看 '+data.reminders.length+' 条旧提醒</summary>'+data.reminders.map(r=>'<p>'+esc([r.text,r.date,r.time,r.repeat?.kind && r.repeat.kind!=='none'?'重复':''].filter(Boolean).join(' '))+'</p>').join('')+'</details>':'')+
      (data.warnings.length?'<details open><summary class="danger">有 '+data.warnings.length+' 项需要核对</summary>'+data.warnings.slice(0,20).map(s=>'<p class="quiet">'+esc(s)+'</p>').join('')+'</details>':'')+
      (host.account?choice('chooseCloud','从旧版 Google Drive 补充','import'):'')+
      (db.migration.manifest.length?choice('report','导出迁移清单'):'')+
      (local?choice('release','管理 '+local+' 条仅本机记录'):'')+
      '<div class="actions">'+btn('laterMigration','暂不导入')+(count || data.manifest.length?btn('applyMigration',data.warnings.length?'导入可用内容':'确认导入','','','primary'):'')+'</div>')
  }
  function ask(title,detail,action,label,value='') {
    modal(title,'<p>'+esc(detail)+'</p><div class="actions">'+btn('cancel','取消')+btn(action,label,'',value,'primary')+'</div>')
  }
  function hydrate(state) {
    db=state
    const p=db.prefs
    $('capture').value=p.draft || ''
    $('query').value=''
    folder=p.folder || ':all'
    selected=p.selected
    if(!current()) selected=visibleNotes()[0]?.id
    mode=null
    theme()
    toggleRail(!mobile.matches)
    renderNote()
    switchMode(p.mode==='notes'?'notes':'todos')
  }
  async function transfer(act) {
    if(syncBusy || reading) throw Error('请等本次同步或导入结束')
    await flush()
    dialog.close()
    if(act==='backup') {
      if(await call('backup')) toast('备份已导出')
    } else if(act==='restore') {
      ask('从备份恢复','恢复会替换本机工作区并暂停同步。请先导出当前备份。','readBackup','选择备份')
    } else if(act==='readBackup') {
      const raw=await call('restore')
      if(!raw) return
      const next=M.open(raw)
      next.cloud={}
      if(syncBusy) throw Error('请等本次同步结束')
      await flush()
      frozen=true
      document.body.inert=true
      try { await call('save',{state:next}) } finally { frozen=false;document.body.inert=false }
      hydrate(next)
      toast('已恢复到本机，同步已暂停')
    } else if(act==='login' || act==='logout') {
      const old=host.account
      await call(act)
      host=await call('status')
      if(old!==host.account) {
        db.cloud={}
        syncError=''
        change(false)
        await flush()
      }
      settings()
    } else if(act==='updates') await call('updates')
    else if(act==='sync') await sync(true)
  }
  async function action(act,value,target) {
    const n=current()
    const task=db.todos.find(r=>r.id===value)
    const f=db.folders.find(r=>r.id===value)
    switch(act) {
      case 'cancel': dialog.close(); return
      case 'switch': menu($('switch').hidden); return
      case 'todos': case 'notes': switchMode(act); return
      case 'minimize': case 'maximize': case 'close': await call('window',{action:act}); return
      case 'settings': settings(); return
      case 'theme': db.prefs.theme=value; theme(); change(false); settings(); return
      case 'type': typeset(); return
      case 'size': db.prefs.size=Number(value); theme(); change(false); typeset(); return
      case 'sync': case 'backup': case 'restore': case 'readBackup': case 'updates':
      case 'login': case 'logout': await transfer(act); return
      case 'migration': await preview(); return
      case 'chooseCloud': chooseCloud();return
      case 'readCloud': {
        const scopes=Object.keys(oldGroups).filter(key=>dialog.querySelector('[data-option="v1-'+key+'"]')?.checked)
        if(!scopes.length) {dialog.querySelector('input').focus();return}
        await preview(false,scopes);return
      }
      case 'report': await call('export',{name:'迁移清单.json',text:JSON.stringify(db.migration,null,2)});return
      case 'laterMigration': db.migration.reviewed=true; imported=null; dialog.close(); change(false); return
      case 'applyMigration': {
        if(syncBusy || !imported) return
        const result=M.migrate(db,imported)
        imported=null
        dialog.close()
        hydrate(result.state)
        await flush()
        toast(db.migration.warnings.length?'已导入可用内容，请在设置中核对清单':'已导入本机，旧文件已保留')
        return
      }
      case 'release':
        modal('仅本机记录','<p>允许后，开启对应栏目同步时会上传全部迁入内容，包括旧版遮挡的内容和附件。只选需要的范围。</p>'+
          choice('allow','允许所有旧待办同步','','todos')+choice('allow','允许所有旧笔记和附件同步','','notes'))
        return
      case 'allow':
        ask('确认更改范围','已允许同步的记录在连接并启用对应栏目后会上传到 Google Drive。','allowConfirmed','允许同步',value);return
      case 'allowConfirmed':
        for(const row of (value==='todos'?db.todos:db.notes.concat(db.folders))) {
          if(row.local) {row.local=false;touch(row)}
        }
        dialog.close();change();toast('已更改同步范围');return
      case 'undo': $('toast').hidden=true;undo?.();undo=null;return
      case 'toggle': case 'erase':
        if(!task) return
        if(act==='erase') task.deleted=true
        else {task.done=!task.done;task.doneAt=task.done?Date.now():null}
        touch(task);renderTasks();change()
        if(act==='erase') toast('已删除待办',()=>{task.deleted=false;touch(task);change();renderTasks()})
        return
      case 'rail': toggleRail(!$('notes').classList.contains('shown')); return
      case 'dismiss': toggleRail(false);return
      case 'all': pick(':all');return
      case 'trash': pick(':trash');return
      case 'pick': pick(value);return
      case 'new': newNote();return
      case 'open': select(value);return
      case 'import': $('file').click();return
      case 'folder': manage('');return
      case 'manage': manage(value);return
      case 'fold': {
        const folded=new Set(db.prefs.folded||[])
        if(!folded.delete(value)) folded.add(value)
        db.prefs.folded=[...folded]
        renderLibrary();change(false);return
      }
      case 'saveFolder': {
        const name=$('name').value.trim(),parent=$('parent').value||null
        if(!name) { $('name').focus();return }
        const row=f||newRow(db.folders)
        M.moveFolder(db,row,parent,actor)
        row.name=name
        if(!f) db.folders.push(row)
        db.prefs.folded=(db.prefs.folded||[]).filter(k=>k!==parent)
        dialog.close()
        if(f) {renderLibrary();renderNote()}
        else pick(row.id)
        change()
        return
      }
      case 'removeFolder':
        if(db.notes.some(x=>!x.deleted && x.folder===value) || db.folders.some(x=>!x.deleted&&x.parent===value))
          throw Error('请先移出其中的笔记和子文件夹')
        f.deleted=true;touch(f);dialog.close()
        if(folder===value) pick(':all')
        else renderLibrary()
        change()
        toast('已删除空文件夹',()=>{f.deleted=false;touch(f);change();renderLibrary()})
        return
      case 'more': more();return
      case 'move': modal('移动笔记','<p>'+folderPicker(n.folder)+'</p>'+btn('moveHere','移到这里','','','primary'));return
      case 'moveHere':
        n.folder=$('parent').value||null
        folder=n.folder || ':all'
        $('query').value=''
        touch(n);dialog.close();select(n.id);change();return
      case 'earlier': case 'later': {
        const rows=visibleNotes()
        reorder(rows,n.id,rows.indexOf(n)+(act==='earlier'?-1:1))
        dialog.close();return
      }
      case 'shareNote':
        ask('允许这篇笔记同步','这篇笔记的正文、历史和附件会随笔记同步。仅本机文件夹的名称不会上传。','shareOne','允许');return
      case 'shareOne': n.local=false;touch(n);dialog.close();change();return
      case 'history':
        modal('历史版本',n.history.length?n.history.map((h,i)=>choice('version',date(h.updated)+'　'+(h.title||E.text(h.html).slice(0,30)),'history',i)).join(''):'<p class="quiet">还没有历史版本</p>')
        return
      case 'version': {
        const h=n.history[Number(value)]
        modal(h.title || '历史版本','<p class="quiet">'+date(h.updated)+'</p><section style="overflow-wrap:anywhere;overflow:auto">'+E.clean(h.html)+'</section><div class="actions">'+btn('history','返回')+btn('restoreVersion','恢复此版本','',value,'primary')+'</div>')
        return
      }
      case 'restoreVersion': {
        const h=n.history[Number(value)], old={title:n.title,html:n.html,updated:n.updated}
        n.title=h.title;n.html=h.html
        M.addHistory(n,old);touch(n);dialog.close();select(n.id);change();return
      }
      case 'delete':
        n.deleted=true;touch(n);dialog.close();change();select(visibleNotes()[0]?.id)
        toast('已移至回收站',()=>{n.deleted=false;touch(n);change();folder=n.folder||':all';select(n.id)})
        return
      case 'undelete':
        n.deleted=false;touch(n);change();folder=currentFolder()?.id || ':all';select(n.id);return
      case 'html': case 'md': {
        const title=label(n)
        const text=act==='md'?'# '+title.replace(/\n/g,' ')+'\n\n'+E.markdown(n.html):E.exportHTML(title,n.html)
        const name=title.slice(0,80).replace(/[\\/:*?"<>|]/g,'_')+'.'+act
        dialog.close()
        if(await call('export',{name,text})) toast('已导出笔记')
        return
      }
      case 'attachment': {
        const file=n.attachments[Number(value)]
        if(/^data:application\/json[^,]*;base64,/.test(file.data)) {
          const bytes=Uint8Array.from(atob(file.data.split(',')[1]),c=>c.charCodeAt(0))
          await call('export',{name:file.name,text:new TextDecoder().decode(bytes)})
        } else if(/^data:image\/(png|jpeg|gif|webp);base64,/.test(file.data)) {
          modal(file.name,'<img alt="" src="'+esc(file.data)+'">')
        }
        return
      }
    }
  }
  function wire() {
    document.querySelectorAll('[data-icon]').forEach(el=>el.innerHTML=icon(el.dataset.icon))
    if(host.platform==='windows') {
      $('window-tools').hidden=false
      $('window-tools').innerHTML=btn('minimize','最小化','minimize')+btn('maximize','最大化或还原','maximize')+btn('close','关闭','close')
    }
    document.addEventListener('click',e=>{
      const b=e.target.closest('[data-act]')
      if(!e.target.closest('#brand,#switch')) menu(false)
      if(frozen || !b || b.disabled || e.target.closest('.editor-host,[contenteditable]')) return
      run(()=>action(b.dataset.act,b.dataset.value,b))
    })
    $('quick').onsubmit=e=>{
      e.preventDefault()
      const text=$('capture').value.trim()
      if(text) {
        db.todos.push(touch({...newRow(db.todos),text,done:false}))
        $('capture').value=''
        change();renderTasks()
      }
      $('capture').focus()
    }
    $('capture').oninput=()=>change(false)
    $('completed').ontoggle=fitAll
    $('todos').addEventListener('input',e=>{
      if(!e.target.dataset.task) return
      const row=db.todos.find(r=>r.id===e.target.dataset.task)
      fit(e.target)
      if(e.target.value.trim()) {row.text=e.target.value;touch(row);change()}
    })
    $('todos').addEventListener('focusout',e=>{
      if(e.target.dataset.task && !e.target.value.trim()) e.target.value=db.todos.find(t=>t.id===e.target.dataset.task)?.text || ''
    })
    $('query').oninput=renderLibrary
    $('file').onchange=()=>run(async()=>{
      for(const file of $('file').files) {
        const text=await file.text(), name=file.name.replace(/\.[^.]+$/,'')
        const html=/\.html?$/i.test(file.name)?E.clean(text):/\.txt$/i.test(file.name)?'<p>'+esc(text).replace(/\r?\n/g,'<br>')+'</p>':E.fromMarkdown(text)
        newNote(name,html)
      }
      $('file').value=''
    })
    dialog.addEventListener('change',e=>run(async()=>{
      const key=e.target.dataset.option
      if(!key) return
      if(key.startsWith('v1-')) {
        dialog.querySelector('[data-act=readCloud]').disabled=!dialog.querySelector('input:checked')
        return
      }
      if(['notes','todos'].includes(key)) {
        if(syncBusy || !host.account) return
        if(db.cloud.account!==host.account) db.cloud={account:host.account}
        db.cloud[key]=e.target.checked
        change(false);await flush()
        if(db.cloud[key]) { dialog.close();await sync(true) }
      } else if(['serif','loose','wide'].includes(key)){
        db.prefs[key]=e.target.checked;theme();change(false)
      }
    }))
    document.addEventListener('keydown',e=>{
      if(e.isComposing || dialog.open) return
      if(e.altKey && ['1','2'].includes(e.key)) {e.preventDefault(); switchMode(e.key==='1'?'todos':'notes');return}
      if(e.key==='Escape') {window.toolboxBack();return}
      if(e.key==='Enter' && e.target.dataset.task) {e.preventDefault();e.target.blur()}
      const key=e.target.dataset.task || (e.target.classList.contains('handle')?e.target.dataset.value:'')
      if(e.altKey && key && ['ArrowUp','ArrowDown'].includes(e.key)) {
        e.preventDefault()
        const rows=M.orderedTodos(live(db.todos)).filter(t=>!t.done),idx=rows.findIndex(t=>t.id===key)
        reorder(rows,key,idx+(e.key==='ArrowUp'?-1:1))
        document.querySelector('[data-task="'+key+'"]')?.focus()
      }
      if((e.ctrlKey||e.metaKey) && e.key.toLowerCase()==='s'){e.preventDefault();run(flush)}
      if(mode==='notes' && (e.ctrlKey||e.metaKey) && e.key.toLowerCase()==='n'){e.preventDefault();newNote()}
    })
    $('active').onpointerdown=e=>{
      const handle=e.target.closest('.handle')
      if(!handle) return
      e.preventDefault()
      handle.setPointerCapture(e.pointerId)
      let target
      handle.onpointermove=ev=>{
        target?.classList.remove('target')
        target=document.elementFromPoint(ev.clientX,ev.clientY)?.closest('#active .task')
        target?.classList.add('target')
      }
      handle.onpointercancel=()=>target?.classList.remove('target')
      handle.onpointerup=()=>{
        if(!target) return
        target.classList.remove('target')
        const rows=M.orderedTodos(live(db.todos)).filter(r=>!r.done)
        reorder(rows,handle.dataset.value,rows.findIndex(r=>r.id===target.dataset.key))
      }
    }
    $('documents').ondragstart=e=>{if(e.target.closest('.doc')) e.dataTransfer.setData('application/x-toolbox-note',e.target.closest('.doc').dataset.value)}
    $('documents').ondragover=e=>{if(e.dataTransfer.types.includes('application/x-toolbox-note')) e.preventDefault()}
    $('documents').ondrop=e=>{
      e.preventDefault()
      const target=e.target.closest('.doc'), rows=visibleNotes()
      if(target && currentFolder() && !$('query').value) reorder(rows,e.dataTransfer.getData('application/x-toolbox-note'),rows.findIndex(r=>r.id===target.dataset.value))
    }
    window.toolboxBack=()=>{
      const editing=document.querySelector('.te-dialog[open]')
      if(editing) editing.close()
      else if(dialog.open) dialog.close()
      else if(!$('switch').hidden) menu(false)
      else if(mode==='notes' && mobile.matches && $('notes').classList.contains('shown')) toggleRail(false)
      else return false
      return true
    }
    window.addEventListener('resize',fitAll)
    mobile.addEventListener('change',()=>toggleRail(!mobile.matches))
    systemDark.addEventListener('change',theme)
    window.addEventListener('online',()=>scheduleSync(1000))
    const savePosition=()=>{if(db){change(false);run(flush)}}
    window.addEventListener('toolbox-pausing',savePosition)
    document.addEventListener('visibilitychange',()=>{if(document.hidden) savePosition(); else scheduleSync(1000)})
    window.addEventListener('focus',()=>scheduleSync(1800))
    setInterval(()=>{if(!document.hidden && !syncBusy) scheduleSync(1000)},90000)
  }
  window.addEventListener('toolbox-closing',()=>run(async()=>{
    if(db) { change(false); await flush() }
    await call('window',{action:'closed'})
  }))
  async function start() {
    const [data,statusInfo]=await Promise.all([call('load'),call('status').catch(()=>({account:null,platform:window.NativeWorkspace?'android':'windows'}))])
    host=statusInfo
    wire()
    db=M.open(data)
    if(!db.migration.reviewed) {
      // Never write an empty library before the verified migration snapshot.
      frozen=true
      try { await preview(true) }
      catch(error) { db=null; throw error }
      finally { frozen=false }
    }
    hydrate(db)
    scheduleSync(1500)
  }
  start().catch(e=>{
    fail(e)
    if(!db) {
      dialog.querySelector('button').onclick=()=>location.reload()
      dialog.querySelector('.primary').textContent='重试'
      dialog.querySelector('.primary').onclick=()=>location.reload()
    }
  })
})()
