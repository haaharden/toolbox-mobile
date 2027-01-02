// Desktop and Android both run this offline app against a narrowly scoped host.
;(() => {
  'use strict'
  const $ = id => document.getElementById(id)
  const M = globalThis.ToolboxModel, E = globalThis.ToolboxEditor
  const actor = M.id()
  const call = (method,payload={}) => window.toolbox.invoke(method,payload)
  const paths = {
    expand:'M4 10V4h6m4 0h6v6m0 4v6h-6m-4 0H4v-6',
    shrink:'M10 4v6H4m16 0h-6V4m0 16v-6h6M4 14h6v6',
    restore:'M8 8V4h12v12h-4M4 8h12v12H4z',
    cloud:'M6 18a5 5 0 1 1 .5-10 6 6 0 0 1 11.5 2 4 4 0 0 1 0 8z',
    box:'M12 2 3 7v10l9 5 9-5V7zM3 7l9 5 9-5M12 12v10M7.5 4.5l9 5',
    rotate:'M3 12a9 9 0 1 1 3 7M3 5v7h7',
    file:'M6 3h8l5 5v13H6zM14 3v6h5M9 13h7M9 17h5',
    book:'M12 6Q6 3 2 5v14q5-2 10 1 5-3 10-1V5q-4-2-10 1v14',
    folderOpen:'M3 18V5h7l2 2h8v3M3 19l2-9h17l-3 9z',
    repeat:'M3 11V9a4 4 0 0 1 4-4h13l-3-3M20 5l-3 3M21 13v2a4 4 0 0 1-4 4H4l3-3M4 19l3 3',
    clock:'M21 12a9 9 0 1 1-18 0 9 9 0 1 1 18 0M12 6v6l4 2',
    calendar:'M5 5h14a2 2 0 0 1 2 2v12a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2V7a2 2 0 0 1 2-2zM7 3v4M17 3v4M3 10h18M8 15h2',
    outline:'M4 6h.1M8 6h12M4 12h.1M8 12h9M4 18h.1M8 18h12',
    pin:'m15 3 6 6-3 1-5 5v4l-8-8h4l5-5zM9 15l-6 6', plus:'M12 5v14M5 12h14', down:'M6 9l6 6 6-6', next:'M9 6l6 6-6 6',
    tick:'M4 12l5 5L20 6', square:'M7 3h10a4 4 0 0 1 4 4v10a4 4 0 0 1-4 4H7a4 4 0 0 1-4-4V7a4 4 0 0 1 4-4z',
    enter:'M20 6v9H5m5-5-5 5 5 5', close:'M6 6l12 12M6 18 18 6', maximize:'M5 5h14v14H5z',
    minimize:'M5 12h14',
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
  const icon=(name,size=18)=>'<svg aria-hidden="true" width="'+size+'" height="'+size+'" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="'+(name==='more'?3:1.7)+'" stroke-linecap="round" stroke-linejoin="round"><path d="'+paths[name]+'"/></svg>'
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
  const current=()=>blank && blank.id===selected ? blank : db.notes.find(n=>n.id===selected)
  const currentFolder=()=>db.folders.find(f=>f.id===folder && !f.deleted)
  const touch=row=>M.touch(row,actor)
  const activeScope=s=>Boolean(host.account && db.cloud.account===host.account && db.cloud[s]===true)
  const newRow=rows=>({id:M.id(),created:Date.now(),updated:Date.now(),order:rows.reduce((max,r)=>Math.max(max,r.order),0)+1,deleted:false})
  function toast(text,action,actionLabel='撤销') {
    clearTimeout(toastTimer)
    undo=action
    $('toast').innerHTML=esc(text)+(action?btn('undo',actionLabel):'')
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
    $('status').textContent=saveError?'本机保存失败':mode==='notes'?saveHint:''
    $('status').title=saveError
    $('save-retry').hidden=!saveError
  }
  function change(data=true,scope=mode) {
    if(data && scope) delete db.cloud[scope+'VerifiedAt']
    version++
    if(data && scope==='notes') {
      dirtyNote=version
      clearTimeout(savedTimer);clearTimeout(savingTimer)
      saveHint='';status()
      savingTimer=setTimeout(()=>{saveHint='保存中…';status()},1100)
    }
    clearTimeout(saveTimer)
    const delay=data && scope==='notes'?800:250
    saveTimer=setTimeout(()=>flush().catch(fail),delay)
    if (data) scheduleSync()
  }
  function remember() {
    if(!db) return
    workbench?.flushActive?.()
    Object.assign(db.prefs,{mode,folder,selected:blank?undefined:selected,draft:$('capture').value})
    capture()
    workbench?.syncPrefs?.()
    if(db.prefs.draft.trim()) db.prefs.draftSchedule={day:draftDay,time:$('alarmTime').value,cycle:draftCycle}
    else delete db.prefs.draftSchedule
    if(mode==='notes') db.prefs.scroll=$('paper')?.scrollTop||0
    else db.prefs.top=$('todos').scrollTop
  }
  async function flush() {
    clearTimeout(saveTimer)
    if(!db || !mode || frozen) return
    workbench?.flushActive?.()
    if(pending) { await pending; if(persisted<version) return flush(); return }
    if(persisted===version) return
    remember()
    const v=version
    pending=call('save',{state:db}).then(result=>{
      if(result===false) throw Error('无法保存到本机')
      persisted=v
      saveError=''
      if(dirtyNote && dirtyNote<=v) {
        dirtyNote=0;clearTimeout(savingTimer)
        saveHint='已存本机'
        savedTimer=setTimeout(()=>{saveHint='';status()},1800)
      }
    }).catch(e=>{saveError=e?.message||String(e);throw e}).finally(()=>{pending=null;status()})
    await pending
    if(persisted<version) await flush()
  }
  function theme() {
    const p=db.prefs, root=document.documentElement
    const modeVal=p.theme==='dark'?'dark':p.theme==='light'?'light':'system'
    root.dataset.theme=modeVal==='dark' || (modeVal!=='light' && systemDark.matches)?'dark':'light'
    call('theme',{mode:modeVal}).catch(()=>{})
    const size=[15,17,19,21].includes(p.size)?p.size:17
    const measure=p.measure || (p.wide?'wide':'narrow')
    root.style.setProperty('--body-size',size+'px')
    root.style.setProperty('--body-font',p.serif?'var(--serif)':'var(--sans)')
    root.dataset.measure=measure
    root.style.setProperty('--measure',measure==='full'?'100%':measure==='wide'?'940px':'720px')
    root.style.setProperty('--leading',p.loose?'2.1':'1.85')
    try {
      localStorage.setItem('toolbox.theme',modeVal)
      localStorage.setItem('toolbox.typo',JSON.stringify({size,serif:Boolean(p.serif),measure,loose:Boolean(p.loose)}))
    } catch { /* ignore storage restrictions */ }
  }
  function fit(el) {
    if(!el?.offsetWidth) return
    el.style.height='auto'
    el.style.height=el.scrollHeight+'px'
  }
  function fitAll(scope=document){
    const fields=[...scope.querySelectorAll(mode==='todos'?'.task textarea':'.wb-title,#title')]
    for(const f of fields) f.style.height='auto'
    const heights=fields.map(f=>f.scrollHeight)
    fields.forEach((f,i)=>{if(heights[i]) f.style.height=heights[i]+'px'})
  }
  const today=()=>M.dayKey(new Date())
  let displayedDay, draftDay, nativeEdit=null, clickTimer
  const isAndroid=()=>host.platform==='android' && !!window.NativeWorkspace
  let customTime=false, draftCycle=null
  function resetDraft() {
    const next=M.nextHour()
    draftCycle=null
    draftDay=next.day
    $('alarmTime').value=next.time
    customTime=false
  }
  let alarmDiag=null
  function updateAccess() {
    if(!window.NativeWorkspace) return
    call('alarmDiagnostics').catch(()=>call('alarmAccess').then(summary=>({summary}))).then(diag=>{
      alarmDiag=diag && typeof diag==='object' ? diag : {summary:diag||''}
      access=alarmDiag.summary || ''
      const btn=$('permission')
      const messages={
        notifications:'开启通知，接收待办提醒', ordinary:'开启「待办提醒」通知', exact:'允许闹钟和提醒，避免延迟',
        strong:'开启强提醒顶部横幅通知', fullscreen:'允许全屏通知，锁屏时直接显示闹钟',
        volume:'闹钟音量为零，点此调高音量'
      }
      btn.textContent=messages[access]||''
      showAccessHint()
      if(inPanel() && section==='general') settings(section,true)
    }).catch(()=>{})
  }
  function showAccessHint() {
    const btn=$('permission')
    btn.hidden=!btn.textContent || ['strong','fullscreen','volume'].includes(access) &&
      !db.todos.some(t=>t.strongAlert && t.time && !t.done && !t.deleted)
  }
  function persistSchedule() {
    change(true,'todos')
    renderTasks()
    workbench?.refreshAllTodosViews()
    run(flush)
  }
  function dateButton() {
    ToolboxPickers.controls($('quickPick'),draftDay,$('alarmTime').value,(d,time)=>{
      customTime=true
      if(d!==draftDay && draftCycle) draftCycle.anchor=d
      draftDay=d
      $('alarmTime').value=time
      change(false)
    },true)
    $('cycle').innerHTML=icon('repeat',15)+'<span>'+M.frequency(draftCycle)+'</span>'
    $('cycle').classList.toggle('on',!!draftCycle)
  }
  const groupTitle=g=>'<strong>'+esc(g.relative||g.date)+'</strong>'+
    (g.day?'<span>'+(g.relative?g.date+' · ':'')+g.week+'</span>':'')
  function reminderBadge(t) {
    if(t.done || !(t.time || t.cycle)) return ''
    const repeat=t.cycle?M.frequency(t.cycle):''
    const label=[t.strongAlert?'强提醒':'',repeat,t.time].filter(Boolean).join(' ')
    const action=t.time?'quickTime':'taskMenu'
    return '<button class="due'+(t.strongAlert?' strong':'')+'" data-act="'+action+'" data-value="'+t.id+'" '+
      'aria-label="调整提醒 '+esc(label)+'" title="'+esc(label)+'">'+icon(repeat?'repeat':'clock',13)+
      (t.strongAlert?'<span>强提醒</span>':'')+
      (repeat?'<span class="repeat-tag">'+esc(repeat)+'</span>':'')+
      (t.time?'<time>'+t.time+'</time>':'')+'</button>'
  }
  function renderTasks() {
    cancelSlide()
    displayedDay=today()
    if(isAndroid()) showAccessHint()
    dateButton()
    const currentRange=range()
    const view=M.taskView(db.todos,currentRange)
    const focused=currentRange==='today'
    $('count').textContent=view.all
    $('today-count').textContent=view.today
    for(const b of $('ranges').children) b.setAttribute('aria-pressed',b.dataset.value===currentRange)
    const now=new Date(), total=view.finished+view.today
    $('dateline').textContent=(now.getMonth()+1)+'月'+now.getDate()+'日 · 周'+'日一二三四五六'[now.getDay()]
    $('progress').hidden=!focused || !total
    $('progress').innerHTML='<span class="ring" style="--sweep:'+Math.round(360*view.finished/(total||1))+'deg"></span>今日完成 '+view.finished+' / '+total
    drawList($('task-page'),view,focused)
    fitAll()
  }
  function drawList(page,view,focused) {
    const overdue=page.querySelector('.overdue'), history=page.querySelector('.completed')
    overdue.hidden=!focused || !view.overdue.length
    overdue.innerHTML='<span>'+view.overdue.length+' 项已逾期</span>'+btn('postpone','顺延今日')
    const completed=view.done.reduce((n,g)=>n+g.items.length,0)
    history.hidden=!completed
    history.querySelector('summary').innerHTML=icon('next',15)+(focused?'今日已完成':'已完成')+' <span>'+completed+'</span>'
    function task({row:t,depth}) {
      return '<div class="task" data-key="'+t.id+'" style="--indent:'+depth+'" title="'+esc(t.categoryName||'')+'">'+
        btn('toggle',t.done?'恢复待办':'完成待办',t.done?'checked':'square',t.id)+
        '<div class="task-text"><textarea rows="1" aria-label="编辑待办" data-task="'+t.id+'" readonly enterkeyhint="enter">'+esc(t.text)+'</textarea>'+(t.done?'':'<span class="touch-edit" aria-hidden="true"></span>')+'</div>'+
        (t.pinned && !t.done?'<span class="pinned" title="已置顶">'+icon('pin',14)+'</span>':'')+
        reminderBadge(t)+
        btn('taskMenu',t.done?'查看安排或删除':'调整日期、时间和重复，或删除','more',t.id,'options')+'</div>'
    }
    for(const done of [false,true]) {
      const el=page.querySelector(done?'.done-list':'.active-list')
      if(done && !history.open) {el.replaceChildren();continue}
      const groups=done?view.done:view.active
      el.innerHTML=groups.map(g=>'<section class="group'+(g.day===displayedDay?' today':'')+'" data-day="'+g.day+'">'+
        '<h2>'+groupTitle(g)+'<span class="fill"></span><span>'+g.items.length+' 项</span></h2>'+
        g.items.map(task).join('')+'</section>').join('')
    }
    if(!view.active.length) {
      const message=focused?(view.finished?'今日待办已清空':'今日暂无待办'):completed?'待办都完成了':'还没有待办'
      page.querySelector('.active-list').innerHTML='<div class="clear">'+icon('checked',26)+'<strong>'+message+'</strong>'+
        (focused && view.all?btn('range','所有 '+view.all+' 项','','all'):btn('fullCreate','添加待办','plus','','empty-add'))+'</div>'
    }
  }
  function revealTask(t) {
    if(!t.done && (!t.day || t.day>today())) db.prefs.range='all'
    persistSchedule()
    document.querySelector('[data-task="'+t.id+'"]')?.scrollIntoView({block:'nearest'})
  }
  const childrenOf=t=>t?live(db.todos).filter(r=>r.parentId===t.id).map(({id,text,done})=>({id,text,done})):[]
  function saveChildren(parent,items) {
    if(!items || parent.parentId) return []
    const undo=[]
    for(const item of items) {
      const text=item.text.trim()
      if(!item.id) {
        if(!text || item.deleted) continue
        const child=touch({...newRow(db.todos),parentId:parent.id,local:!!parent.local,text,done:!!item.done,doneAt:item.done?Date.now():null})
        db.todos.push(child)
        undo.push(()=>{child.deleted=true;touch(child)})
        continue
      }
      const child=db.todos.find(t=>t.id===item.id && !t.deleted && t.parentId===parent.id)
      if(!child) continue
      const before={text:child.text,done:child.done,doneAt:child.doneAt,deleted:false}
      if(item.deleted) child.deleted=true
      else {
        if(text && text!==child.text.trim()) child.text=text
        if(!!item.done!==child.done) {child.done=!!item.done;child.doneAt=child.done?Date.now():null}
      }
      if(!child.deleted && before.text===child.text && before.done===child.done) continue
      touch(child)
      undo.push(()=>{Object.assign(child,before);touch(child)})
    }
    return undo
  }
  function submitTask(task,text,day,time,cycle,options={}) {
    const flags={pinned:!!options.pinned,strongAlert:!!(time && options.strongAlert)}
    if(task) {
      const prior={text:task.text,day:task.day,time:task.time,cycle:task.cycle,pinned:!!task.pinned,strongAlert:!!task.strongAlert}
      const next={text,day,time,cycle,...flags}
      const revert=saveChildren(task,options.children)
      const changed=JSON.stringify(prior)!==JSON.stringify(next)
      if(!changed && !revert.length) return
      if(changed) {Object.assign(task,next);touch(task)}
      revealTask(task)
      toast('已保存',()=>{
        for(const restore of revert) restore()
        if(changed) {Object.assign(task,prior);touch(task)}
        revealTask(task)
      })
    } else {
      const added=touch({...newRow(db.todos),text,day,time,cycle,...flags,done:false})
      db.todos.push(added)
      saveChildren(added,options.children)
      $('capture').value=''
      resetDraft()
      revealTask(added)
    }
  }
  window.toolboxTaskDraft=value=>{
    if(!nativeEdit || !value?.text) return
    db.prefs.editDraft={id:nativeEdit.id,updated:nativeEdit.updated,value}
    change(false)
  }
  async function editMobile(task,resume) {
    if(nativeEdit || frozen) return
    const day=task?.cycle && !task.done?M.occurrence(task,today()):task?.day
    const defaults=customTime || $('capture').value?{day:draftDay,time:$('alarmTime').value||null,cycle:draftCycle}:M.nextHour()
    const fields=resume || (task?{text:task.text,day,time:task.time,cycle:task.cycle,pinned:task.pinned,strongAlert:task.strongAlert}:{...defaults,text:$('capture').value})
    nativeEdit={id:task?.id||null,updated:task?.updated}
    try {
      document.activeElement?.blur()
      const result=await call('editTask',{children:childrenOf(task),...fields,child:!!task?.parentId,creating:!task})
      if(db.prefs.editDraft?.id===nativeEdit.id){delete db.prefs.editDraft;change(false)}
      if(result?.delete && task) return action('erase',task.id)
      if(!result?.text?.trim()) return
      const sameDay=task && (result.day||null)===(day||null)
      const cycle=M.rule({...result.cycle,anchor:sameDay && task.cycle?.kind===result.cycle?.kind?task.cycle?.anchor:result.day},result.day)
      const unchanged=sameDay && JSON.stringify(cycle)===JSON.stringify(task.cycle||null)
      const due=unchanged?task.day:cycle?M.occurrence({day:result.day,cycle},today()):result.day||null
      submitTask(task,result.text.trim(),due,result.time||null,unchanged?task.cycle:cycle,result)
      await flush()
    } finally {nativeEdit=null;scheduleSync()}
  }
  function pickDate(task,full=false) {
    let day=task?(task.day===undefined?db.todos.find(t=>t.id===task.parentId)?.day:task.day):draftDay
    let time=task?task.time:$('alarmTime').value
    const prior=task?task.cycle:draftCycle
    if(task && !task.done && prior) day=M.occurrence(task,today())
    const initialDay=day
    let kind=prior?.kind||'none'
    const weekdays=new Set(prior?.weekdays||[])
    if(kind==='weekly' && !weekdays.size) weekdays.add(new Date(prior.anchor+'T12:00').getDay())
    const next=new Date()
    next.setDate(next.getDate()+1)
    const choices={none:'不重复',daily:'每天',weekly:'每周',monthly:'每月',yearly:'每年'}
    modal(full?(task?'编辑待办':'新建待办'):task?'调整待办':'安排待办',(full?
      '<label for="task-title">标题</label><textarea id="task-title" rows="2" enterkeyhint="enter" placeholder="写下要做的事…"></textarea><div class="editor-labels"><span>执行日期</span><span>提醒时间</span></div>':
      task?'<p class="clip">'+esc(task.text)+'</p>':'')+
      '<div id="pickers" class="tb-controls"></div>'+
      '<div class="date-options"><button>今天</button><button>明天</button><button>未定日期</button></div>'+
      '<h3>重复</h3><div class="repeat-options">'+Object.entries(choices).map(([k,v])=>'<button data-kind="'+k+'">'+v+'</button>').join('')+'</div>'+
      '<div id="weekdays">'+[1,2,3,4,5,6,0].map(d=>'<button data-week="'+d+'">'+'日一二三四五六'[d]+'</button>').join('')+'</div>'+
      '<div id="period">每 <input id="interval" type="number" min="1" max="999" value="'+(prior?.interval||1)+'" aria-label="重复间隔"> <span></span></div>'+
      (full && !task?.parentId?'<section id="children"><h3>子任务</h3><div id="child-rows"></div><button type="button" id="add-child">＋ 添加子任务</button></section>':'')+
      (full?'<div class="task-flags">'+checkbox('pinTask','置顶',!!task?.pinned)+checkbox('strongTask','手机强提醒',!!task?.strongAlert)+'</div>':'')+
      '<p id="nextDue" class="quiet"></p>'+
      '<div class="actions">'+(task?choice('erase','删除待办','trash',task.id,'danger'):'')+'<span class="fill"></span>'+btn('cancel','取消')+'<button id="applyDate" class="primary">'+(full?(task?'保存':'添加'):'确定')+'</button></div>')
    const children=childrenOf(task)
    if($('child-rows')){
      const add=item=>{
        const row=document.createElement('div')
        row.innerHTML='<input type="checkbox" aria-label="完成子任务"><input type="text" placeholder="输入子任务…" aria-label="子任务内容"><button type="button" aria-label="移除子任务">'+icon('close',14)+'</button>'
        const [toggle,title,remove]=row.children
        toggle.checked=item.done
        toggle.onchange=()=>{item.done=toggle.checked}
        title.value=item.text
        title.oninput=()=>{item.text=title.value}
        title.onkeydown=e=>{if(e.key==='Enter'&&!e.isComposing && title.value.trim()) $('add-child').click()}
        remove.onclick=()=>{item.deleted=true;row.remove()}
        $('child-rows').append(row)
        return title
      }
      children.forEach(add)
      $('add-child').onclick=()=>{
        const item={text:'',done:false}
        children.push(item);add(item).focus()
      }
    }
    const field=$('task-title')
    if(full){
      field.value=task?.text??$('capture').value
      field.oninput=()=>{fit(field);$('applyDate').disabled=!field.value.trim()}
      field.onkeydown=e=>{if(e.key==='Enter' && (e.ctrlKey||e.metaKey) && !e.isComposing){e.preventDefault();$('applyDate').click()}}
      field.oninput()
      field.focus()
      field.setSelectionRange(field.value.length,field.value.length)
    }
    const mount=$('pickers')
    dialog.addEventListener('close',()=>ToolboxPickers.dispose(mount),{once:true})
    function cycle() {
      return M.rule({kind,interval:Number($('interval').value),weekdays:[...weekdays],
        anchor:day===initialDay && kind===prior?.kind?prior.anchor:day},day)
    }
    function paint() {
      const c=cycle()
      for(const b of dialog.querySelectorAll('[data-kind]')) {
        b.disabled=!day && b.dataset.kind!=='none'
        b.setAttribute('aria-pressed',b.dataset.kind===kind)
      }
      $('weekdays').hidden=kind!=='weekly'
      for(const b of $('weekdays').children) b.setAttribute('aria-pressed',weekdays.has(+b.dataset.week))
      $('period').hidden=!c
      $('period').querySelector('span').textContent=choices[kind].slice(1)
      if(full) dialog.querySelector('[data-option=strongTask]').disabled=!day||!time
      const at=day && time?M.nextAlarm({day,time,cycle:c},Date.now()):null
      $('nextDue').textContent=task?.done?'这条待办已完成，恢复后才会提醒':at?'下次提醒　'+date(at):time && day?'所选时间已过，不会补发提醒':day?'已设置日期，不提醒':'未安排日期，不提醒'
    }
    function mountFields() {
      ToolboxPickers.controls(mount,day,time,(d,t)=>{day=d;time=t;paint()})
      paint()
    }
    mountFields()
    dialog.querySelectorAll('.date-options button').forEach((b,i)=>b.onclick=()=>{
      day=[today(),M.dayKey(next),''][i]
      if(!day) kind='none'
      else time ||= M.nextHour().time
      mountFields()
    })
    for(const b of dialog.querySelectorAll('[data-kind]')) b.onclick=()=>{
      kind=b.dataset.kind
      if(kind==='weekly' && !weekdays.size) weekdays.add(new Date(day+'T12:00').getDay())
      paint()
    }
    for(const b of $('weekdays').children) b.onclick=()=>{
      const d=+b.dataset.week
      if(!weekdays.has(d)) weekdays.add(d)
      else if(weekdays.size>1) weekdays.delete(d)
      paint()
    }
    $('interval').oninput=paint
    $('applyDate').onclick=()=>{
      if(kind!=='none' && (!$('interval').value || !$('interval').reportValidity())) {
        $('interval').focus()
        $('nextDue').textContent='重复间隔应为 1 至 999 的整数'
        return
      }
      const c=cycle(), scheduled=c?M.occurrence({day,cycle:c},today()):day
      if(!task && scheduled && time && !c && Date.parse(scheduled+'T'+time)<=Date.now()) {
        $('nextDue').textContent='提醒时间已过，请重新选择时间或清除提醒'
        return
      }
      dialog.close()
      if(full) {
        const unchanged=task && initialDay===day && JSON.stringify(task.cycle||null)===JSON.stringify(c)
        submitTask(task,field.value.trim(),unchanged?task.day:scheduled||null,scheduled?time||null:null,unchanged?task.cycle:c,{children,pinned:dialog.querySelector('[data-option=pinTask]').checked,strongAlert:dialog.querySelector('[data-option=strongTask]').checked})
      } else if(task) {
        Object.assign(task,{day:scheduled||null,time:scheduled?time||null:null,cycle:c})
        touch(task);revealTask(task)
      } else {
        draftDay=scheduled||null
        customTime=true
        draftCycle=c
        $('alarmTime').value=scheduled?time||'':''
        change(false)
        dateButton()
        $('capture').focus()
      }
    }
  }
  function reorder(rows,key,target) {
    const idx=rows.findIndex(t=>t.id===key)
    if(idx<0 || target<0 || target>=rows.length || idx===target) return
    rows.splice(target,0,rows.splice(idx,1)[0])
    rows.forEach((r,i)=>{ if(r.order!==i+1){r.order=i+1;touch(r)} })
    change()
    if(mode==='todos') renderTasks()
    else {shelf.invalidate();renderLibrary()}
  }
  function toggleRail(shown) {
    $('notes').classList.toggle('shown',shown)
    fitAll()
    if(shown) $('documents').querySelector('.current')?.scrollIntoView({block:'nearest'})
  }
  function menu(open) {
    $('switch').hidden=!open
    $('brand').setAttribute('aria-expanded',String(open))
    if(open) $('switch').innerHTML=['todos','notes'].map((k,i)=>
      '<button role="menuitemradio" aria-checked="'+(mode===k)+'" data-act="'+k+'">'+icon(i?'note':'checked')+(i?'笔记':'待办')+'<span class="fill"></span>'+
      (mode===k?icon('tick',16):host.platform==='windows'?'<kbd>Alt + '+(i+1)+'</kbd>':'')+'</button>').join('')
  }
  function switchMode(next) {
    const initial=mode==null
    menu(false)
    if(next===mode) return
    cancelSlide()
    if(!initial) {undo=null;$('toast').hidden=true}
    if(mode==='notes') {capture();shelf.hide();shelf.clear();db.prefs.scroll=$('paper')?.scrollTop||0}
    if(mode==='todos') db.prefs.top=$('todos').scrollTop
    mode=next
    $('todos').hidden=mode!=='todos'
    $('notes').hidden=mode!=='notes'
    if(mode==='notes') {
      if(!workbench.activePane() || !$('page')?.childElementCount) restoreWorkbench()
      else workbench.fitAllTitles()
      renderLibrary()
      $('documents').querySelector('.current')?.scrollIntoView({block:'nearest'})
      const paperEl=$('paper')
      if(paperEl && !paperEl.scrollTop && (!initial||!positions().some(r=>r?.id===selected))) paperEl.scrollTop=db.prefs.scroll || 0
    } else {
      renderTasks()
      $('todos').scrollTop=db.prefs.top || 0
    }
    if(!initial) {change(false);run(flush)}
  }
  const plainCache=new WeakMap()
  function plain(n) {
    const cached=plainCache.get(n)
    if(cached?.html===n.html) return cached.value
    const value=E.text(n.html.replace(/<img\b[^>]*>/gi,' ')).replace(/\s+/g,' ').trim()
    plainCache.set(n,{value,html:n.html})
    return value
  }
  const label=n=>n.title.trim() || plain(n).slice(0,42) || '无标题笔记'
  const N=globalThis.ToolboxNotebook, K=globalThis.ToolboxKnowledge, WB=globalThis.ToolboxWorkbench
  const inTrash=()=>folder===':trash'
  const destination=()=>inTrash()?null:(current()?current().folder:currentFolder()?.id)||null
  let blank=null, draftReturnId, returnId, importFolder, directoryWrite, dirtyNote=0, savedTimer, savingTimer, saveHint=''
  let knowledgeCache=null
  const invalidateKnowledge=()=>{knowledgeCache=null}
  const getKnowledge=()=>knowledgeCache??=K.buildIndex(db,plain,label)
  const getNoteById=id=>blank && blank.id===id ? blank : db.notes.find(n=>n.id===id)
  const activeEd=()=>workbench?.activeEditor()||null

  const palette=K.createPalette({
    getNotes:()=>{
      const kIdx=getKnowledge()
      return db.notes.filter(n=>!n.deleted).map(n=>({
        id:n.id, title:label(n), path:path(n.folder), plain:plain(n), updated:n.updated, tags:kIdx.noteTags.get(n.id)||[]
      }))
    },
    getRecentIds:()=>workbench?.getRecentIds()||[],
    onOpenNote:(id,opts)=>{
      if(mode!=='notes') switchMode('notes')
      const row=getNoteById(id)
      if(!row||row.deleted) return
      folder=row.folder||':all'
      reveal(row.folder)
      if(opts?.split) workbench.openNoteInSplit(null,'right',id)
      else workbench.openNote(id,{newTab:opts?.newTab})
      selected=id
      renderLibrary()
    },
    onCreateNote:(title,opts)=>{
      if(mode!=='notes') switchMode('notes')
      const n=newNote(title,'',destination(),{silent:true})
      if(!n) return
      if(opts?.split) workbench.openNoteInSplit(null,'right',n.id)
      else workbench.openNote(n.id,{newTab:opts?.newTab})
      selected=n.id
      renderLibrary()
      change()
    },
    getCommands:()=>[
      {title:'向右分屏当前笔记',group:'分屏与标签',keywords:'split right horizontal fenping',run:()=>workbench.openNoteInSplit(null,'right')},
      {title:'向下分屏当前笔记',group:'分屏与标签',keywords:'split down vertical fenping',run:()=>workbench.openNoteInSplit(null,'bottom')},
      {title:'在右侧同屏打开今日待办',group:'待办协同',keywords:'todo split task daiban',run:()=>workbench.openTodosTab('right')},
      {title:'均分所有分屏比例',group:'分屏与标签',keywords:'equalize reset split junfen',run:()=>workbench.equalizeSplits()},
      {title:'新建空白标签页',group:'分屏与标签',keywords:'new tab biaoqian',run:()=>workbench.newEmptyTab()},
      {title:'关闭当前标签页',group:'分屏与标签',shortcut:'Ctrl+W',keywords:'close tab guanbi',run:()=>{const g=workbench.activeGroup(),t=workbench.activeTab(g);if(g&&t)workbench.closeTab(g.id,t.id)}},
      {title:'打开 / 折叠右侧大纲面板',group:'右侧面板',shortcut:'Ctrl+\\',keywords:'outline dock dagang',run:()=>workbench.toggleDock('outline')},
      {title:'打开右侧反向链接面板',group:'右侧面板',keywords:'backlinks links fanlian',run:()=>workbench.toggleDock('backlinks',true)},
      {title:'打开右侧今日待办面板',group:'右侧面板',keywords:'todos dock daiban',run:()=>workbench.toggleDock('todos',true)},
      {title:'打开右侧笔记信息与历史',group:'右侧面板',keywords:'info history diff xinxi lishi',run:()=>workbench.toggleDock('info',true)},
      {title:'切换左侧目录栏',group:'视图',keywords:'rail sidebar mulu',run:()=>toggleRail(!$('notes').classList.contains('shown'))},
      {title:'切换阅读 / 编辑模式',group:'编辑',keywords:'read edit yuedu bianji',run:()=>run(()=>action('read'))},
      {title:'切换顶部编辑工具栏',group:'编辑',keywords:'toolbar classic gongjulan',run:()=>{const next=!(db.prefs.showToolbar!==false);db.prefs.showToolbar=next;workbench.setShowToolbarAll(next);change(false);toast(next?'已显示顶部编辑工具栏':'已隐藏顶部编辑工具栏')}},
      {title:'折叠全部章节标题',group:'编辑',keywords:'fold all headings zhedie',run:()=>activeEd()?.foldAll()},
      {title:'展开全部章节标题',group:'编辑',keywords:'unfold expand all zhankai',run:()=>activeEd()?.unfoldAll()},
      {title:'在本文中查找',group:'导航',shortcut:'Ctrl+F',keywords:'find search chazhao',run:()=>findInNote()},
      {title:'新建笔记',group:'笔记',shortcut:'Ctrl+N',keywords:'new note xinjian',run:()=>newNote()},
      {title:'新建文件夹',group:'笔记',keywords:'new folder wenjianjia',run:()=>createFolder()},
      {title:'按标签浏览笔记',group:'导航',keywords:'tags biaoqian',run:()=>shelf.showTag('')},
      {title:'版心宽度：标准 (720px)',group:'排版',keywords:'measure narrow biaozhun',run:()=>{db.prefs.measure='narrow';db.prefs.wide=false;theme();change(false)}},
      {title:'版心宽度：加宽 (940px)',group:'排版',keywords:'measure wide jiakuan',run:()=>{db.prefs.measure='wide';db.prefs.wide=true;theme();change(false)}},
      {title:'版心宽度：铺满当前分屏',group:'排版',keywords:'measure full puman',run:()=>{db.prefs.measure='full';db.prefs.wide=true;theme();change(false)}},
      {title:'切换深色主题',group:'外观',keywords:'dark theme shense',run:()=>{db.prefs.theme='dark';theme();change(false)}},
      {title:'切换浅色主题',group:'外观',keywords:'light theme qianse',run:()=>{db.prefs.theme='light';theme();change(false)}},
      {title:'导出当前笔记为 Markdown',group:'导出',keywords:'export md markdown daochu',run:()=>current()&&run(()=>action('md'))},
      {title:'导出当前笔记为 HTML',group:'导出',keywords:'export html daochu',run:()=>current()&&run(()=>action('html'))},
      {title:'切换到待办视图',group:'导航',shortcut:'Alt+1',keywords:'todos mode daiban',run:()=>switchMode('todos')},
      {title:'立即同步云端',group:'云同步',keywords:'sync cloud tongbu',run:()=>run(()=>sync(true))},
    ],
  })

  const workbench=WB.createWorkbench({
    $, state:()=>db, esc, icon, btn, choice, date, label, plain, path:id=>shelf.index().path(id), mobile,
    getNote:getNoteById,
    isBlank:id=>Boolean(blank && blank.id===id),
    inTrash,
    getRestoreLabel:restoreLabel,
    getShowToolbar:()=>db?.prefs?.showToolbar!==false,
    getKnowledge,
    isFrozen:()=>frozen,
    onReadLink:readLink,
    onLocate:locate,
    onOpenPalette:initial=>palette.open(initial),
    onFilterTag:tag=>shelf.showTag(tag),
    onNewNote:(title,html,at,opts)=>newNote(title,html,at,opts),
    onLayoutChanged:()=>change(false),
    onFocusNote:id=>{
      selected=id
      const n=getNoteById(id)
      if(n && !n.deleted) folder=n.folder||':all'
      renderLibrary()
    },
    onRevise:(n,edit,sourceGroupId)=>revise(n,edit,sourceGroupId),
    onCreateTodoFromText:text=>{
      const next=M.nextHour()
      const added=touch({...newRow(db.todos),text,day:next.day,time:null,cycle:null,pinned:false,strongAlert:false,done:false})
      db.todos.push(added)
      change(true,'todos')
      workbench.refreshAllTodosViews()
      toast('已转为待办：「'+text.slice(0,24)+(text.length>24?'…':'')+'」',()=>{added.deleted=true;touch(added);change(true,'todos');workbench.refreshAllTodosViews()})
    },
    onToggleTodo:id=>{
      run(()=>action('toggle',id))
    },
    onQuickAddTodo:text=>{
      const added=touch({...newRow(db.todos),text,day:today(),time:null,cycle:null,pinned:false,strongAlert:false,done:false})
      db.todos.push(added)
      change(true,'todos')
      workbench.refreshAllTodosViews()
      run(flush)
    },
    getTodayTodos:()=>M.taskView(db.todos,'today'),
  })

  const shelf=ToolboxShelf({
    $,state:()=>db,current,draft:()=>blank,inTrash,destination,icon,esc,label,plain,modal,btn,choice,date,toast,run,change,mobile,
    knowledge:getKnowledge,
    openPalette:initial=>palette.open(initial),
    busy:()=>frozen||mode!=='notes'||inPanel(),rail:toggleRail,fit:()=>fitAll(),fold,locate,open:openNote,returnFromTrash,
    newNote:id=>newNote('','',id),newFolder:createFolder,
    importTo:id=>{importFolder=id;$('file').click()},
    rename(row,name) {
      if('parent' in row) {row.name=name;touch(row);change()}
      else if(row===current()) {
        if($('title')) {$('title').value=name;fit($('title'))}
        revise(row,{title:name})
        workbench.syncNoteAcrossPanes(row.id)
      } else {
        const old={title:row.title,html:row.html,updated:row.updated}
        row.title=name;M.addHistory(row,old);touch(row);change()
        workbench.syncNoteAcrossPanes(row.id)
      }
      invalidateKnowledge()
      shelf.invalidate();refreshTrail()
    },
    commit:commitDirectory,
    afterRemove(replacing,next,prev) {
      invalidateKnowledge()
      if(replacing) {
        folder=next?.folder || (shelf.index().live(prev.folder)?prev.folder:':all')
        select(next?.id,false)
      } else {
        if(blank?.folder && !shelf.index().live(blank.folder)) blank.folder=null
        if(!currentFolder()) folder=current()?.folder||':all'
        workbench.refreshAfterDataChange(selected)
        renderLibrary();refreshTrail();change(false)
      }
    },
    afterRestore(top,opened) {
      invalidateKnowledge()
      if(inTrash()) {
        $('query').value=''
        folder=opened?.folder||':all'
        reveal(opened?.folder)
        select(opened?.id,false)
      } else if(opened) openNote(opened)
      else {renderLibrary();refreshTrail();change(false)}
    },
    afterMove(dest) {
      reveal(dest)
      if(current()) folder=current().folder||':all'
      refreshTrail();renderLibrary();change(false)
    }
  })
  async function commitDirectory(edits) {
    if(frozen||directoryWrite) throw Error('正在保存目录，请稍后重试')
    frozen=true
    document.body.inert=true
    clearTimeout(saveTimer)
    const save=async()=>{
      if(pending) await pending
      remember()
      const v=version
      await N.commit(db,edits,actor,next=>call('save',{state:next}))
      persisted=v
      saveError=''
      scheduleSync()
    }
    try {
      directoryWrite=save()
      await directoryWrite
    } finally {
      directoryWrite=null
      frozen=false;document.body.inert=false
      if(persisted<version) saveTimer=setTimeout(()=>run(flush),250)
      status()
    }
  }
  const path=id=>shelf.index().path(id)
  function visibleNotes() {
    const lib=shelf.index()
    if(inTrash()) return db.notes.filter(r=>r.deleted).sort((a,b)=>b.updated-a.updated)
    if(currentFolder()) return [...(lib.notes.get(folder)||[])]
    return [...lib.documents].sort((a,b)=>b.updated-a.updated)
  }
  function reveal(id) {
    const parents=new Set(M.ancestors(db,id).map(f=>f.id))
    db.prefs.folded=db.prefs.folded.filter(k=>!parents.has(k))
  }
  function renderLibrary(){shelf.render()}
  function refreshTrail() {
    const n=current(), trail=$('trail')
    if(!trail) return
    const crumb=trail.querySelector('.crumb span')
    if(crumb) crumb.textContent=inTrash()?'回收站':path(n?n.folder:folder)||'笔记'
    const local=trail.querySelector('.local-label')
    if(local) local.hidden=!n?.local
  }
  function fold(id) {
    const folded=new Set(db.prefs.folded)
    if(folded.has(id)) folded.delete(id);else folded.add(id)
    db.prefs.folded=[...folded]
    renderLibrary();shelf.focus('f:'+id);change(false)
  }
  function locate(row) {
    if(!row) return
    $('query').value=''
    shelf.setTreeMode()
    shelf.clear()
    reveal('parent' in row?row.id:row.folder)
    toggleRail(true)
    renderLibrary()
    shelf.focus(N.key(row))
    change(false)
  }
  // Positions and bookmarks are local preferences, not synchronized content.
  function positions() {return Array.isArray(db.prefs.places)?db.prefs.places:[]}
  function capture() {
    workbench?.captureAll()
    const ed=activeEd(), paperEl=$('paper'), deskEl=$('desk')
    if(!ed||!selected||blank||mode!=='notes'||$('notes').hidden||!paperEl?.offsetHeight) return
    const mark={id:selected,top:paperEl.scrollTop,read:Boolean(deskEl?.classList.contains('reading')),caret:ed.bookmark()}
    db.prefs.places=[mark,...positions().filter(r=>r?.id!==selected)].slice(0,80)
  }
  function openNote(row,fromTree=false) {
    if(!row) return
    folder=row.deleted?':trash':row.folder||':all'
    if(!row.deleted) reveal(row.folder)
    select(row.id)
    if(fromTree && !mobile.matches && !row.deleted) shelf.focus(N.key(row))
  }
  function returnFromTrash() {
    const previous=db.notes.find(r=>!r.deleted&&r.id===returnId)
    $('query').value=''
    folder=previous?.folder||':all'
    reveal(previous?.folder)
    select(previous?.id,false)
    returnId=null
  }
  function revise(n,edit,sourceGroupId=null) {
    if(!baseRevision || Date.now()-firstEdit>60000) {
      baseRevision={title:n.title,html:n.html,updated:n.updated}
      firstEdit=Date.now()
    }
    Object.assign(n,edit)
    invalidateKnowledge()
    if($('find-bar') && !$('find-bar').hidden) closeFind()
    if(n===blank) {
      if(!n.title.trim()&&!plain(n)&&!/<(?:img|table|hr|figure)\b/i.test(n.html)) return
      blank=null
      db.notes.push(n);shelf.invalidate()
      const trail=$('trail')
      if(trail?.querySelector('[data-act=more]')) trail.querySelector('[data-act=more]').hidden=false
      trail?.querySelector('[data-act=discardDraft]')?.remove()
      renderLibrary()
    }
    if(baseRevision.title || baseRevision.html) M.addHistory(n,baseRevision)
    touch(n)
    change()
    clearTimeout(revise.timer)
    revise.timer=setTimeout(()=>{
      if(n!==current()) return
      shelf.update(n)
    },260)
  }
  function setReading(read) {
    workbench.setReading(read)
  }
  function restoreWorkbench() {
    closeFind()
    baseRevision=null
    workbench.renderLayout(true)
    const restoredId=workbench.activeNoteId()
    if(restoredId && getNoteById(restoredId)) {
      selected=restoredId
      const n=getNoteById(restoredId)
      if(n && !n.deleted) {
        folder=n.folder||':all'
        reveal(n.folder)
      }
    }
    const pane=workbench.activePane()
    const tab=workbench.activeTab()
    const place=positions().find(r=>r?.id===selected)
    if(place && pane?.editor) {
      if(place.read && !tab?.reading && !db.prefs.workbench?.layout) workbench.setReading(true)
      pane.editor.resume(place.caret,!workbench.activeTab()?.reading&&!mobile.matches&&document.activeElement!==$('query'))
    }
    if(pane?.paperEl && !pane.paperEl.scrollTop && Number.isFinite(place?.top)) pane.paperEl.scrollTop=place.top
  }
  function renderNote() {
    closeFind()
    baseRevision=null
    const n=current()
    if(n) {
      const place=positions().find(r=>r?.id===selected)
      workbench.openNote(n.id,{emitFocus:false})
      const pane=workbench.activePane()
      if(place && pane?.editor) {
        if(place.read) workbench.setReading(true)
        pane.editor.resume(place.caret,!place.read&&!mobile.matches&&document.activeElement!==$('query'))
      }
      if(pane?.paperEl && Number.isFinite(place?.top)) pane.paperEl.scrollTop=place.top
    } else {
      workbench.renderLayout(true)
    }
  }
  function select(id,closeDrawer=true) {
    const ed=activeEd()
    if(id===selected && id && $('page')?.childElementCount && Boolean(ed)===!current()?.deleted) {
      if(closeDrawer&&mobile.matches) toggleRail(false)
      return
    }
    capture()
    if(blank?.id!==id) blank=null
    selected=id
    if(closeDrawer && mobile.matches) toggleRail(false)
    renderNote()
    renderLibrary()
    change(false)
  }
  function newNote(title='',html='',at=destination(),opts={}) {
    if(frozen) return null
    const f=db.folders.find(r=>r.id===at&&!r.deleted)
    folder=f?.id||':all'
    shelf.clear()
    $('query').value=''
    reveal(f?.id)
    const n=touch({...newRow(db.notes),folder:f?.id||null,title,html,history:[],attachments:[],local:!!f?.local})
    if(!title&&!html) {
      if(!blank) {capture();draftReturnId=selected}
      blank=n
    } else {
      db.notes.push(n);shelf.invalidate();invalidateKnowledge()
    }
    if(opts?.silent) return n
    select(n.id)
    $('documents').querySelector('.current')?.scrollIntoView({block:'nearest'})
    if(blank) $('title')?.focus()
    else change()
    return n
  }
  function createFolder(parent=null) {
    modal('新建文件夹','<h3>名称</h3><input aria-label="文件夹名称" id="name" maxlength="160" placeholder="文件夹名称">'+
      '<h3>上级文件夹</h3>'+folderPicker(parent)+
      '<div class="actions">'+btn('cancel','取消')+btn('saveFolder','新建','','','primary')+'</div>')
    $('name').select()
    $('name').onkeydown=e=>{if(e.key==='Enter'&&!e.isComposing) dialog.querySelector('[data-act=saveFolder]').click()}
  }
  function folderPicker(value) {
    return '<select aria-label="选择文件夹" id="parent"><option value="">顶层</option>'+
      shelf.index().folders.map(f=>
        '<option value="'+f.id+'" '+(value===f.id?'selected':'')+'>'+esc(path(f.id))+'</option>').join('')+'</select>'
  }
  function restoreLabel(n) {
    const count=shelf.index().groups.get(N.batch(n))?.length||1
    return count===1?'恢复笔记':'恢复整组（'+count+' 项）'
  }
  function readLink(href) {
    if(!href) return
    const web=/^https?:\/\//i.test(href)
    modal('链接','<input id="link-address" aria-label="链接地址" readonly value="'+esc(href)+'">'+
      '<div class="actions">'+btn('copyLink','复制链接')+(web?btn('visit','在浏览器中打开','','','primary'):'')+'</div>')
    $('link-address').select()
  }
  let matches=[], matchAt=0
  function closeFind() {
    const bar=$('find-bar')
    if(bar) bar.hidden=true
    CSS.highlights?.delete('note-matches')
    CSS.highlights?.delete('note-match')
    matches=[]
  }
  function showMatch(step=0) {
    const n=matches.length, countEl=$('find-count')
    if(countEl) countEl.textContent=n?'':'无匹配'
    CSS.highlights?.delete('note-match')
    if(!n) return
    matchAt=(matchAt+step+n)%n
    if(countEl) countEl.textContent=(matchAt+1)+' / '+n+(n===5000?'+':'')
    const found=matches[matchAt]
    if(CSS.highlights) CSS.highlights.set('note-match',new Highlight(found))
    const paper=$('paper')
    if(paper) paper.scrollTop+=found.getBoundingClientRect().top-paper.getBoundingClientRect().top-paper.clientHeight*.35
  }
  function findInNote() {
    const ed=activeEd(), bar=$('find-bar'), input=$('find-text')
    if(!ed || !bar || !input) return
    bar.hidden=false
    input.oninput=()=>{
      const q=input.value.trim()
      matches=E.matches(activeEd()?.element,q)
      matchAt=0
      if(CSS.highlights) CSS.highlights.set('note-matches',new Highlight(...matches))
      showMatch()
      if(!q && $('find-count')) $('find-count').textContent=''
    }
    input.onkeydown=e=>{
      if(e.key==='Enter'&&!e.isComposing) {e.preventDefault();showMatch(e.shiftKey?-1:1)}
    }
    input.focus();input.select();input.oninput()
  }
  function chapters() {
    return Array.from($('page')?.querySelectorAll('.te-body :is(h1,h2,h3,h4,h5,h6)')||[])
  }
  function more() {
    const n=current(), list=visibleNotes(), idx=list.indexOf(n)
    const ordered=currentFolder() && !$('query').value
    modal(label(n),'<p class="quiet">'+esc(date(n.updated))+(n.local?'　仅留在本机':'')+'</p>'+
      choice('find','在本文中查找','search')+choice('splitRight','向右分屏','panel')+choice('splitDown','向下分屏','panel')+
      choice('move','移动到文件夹','folder')+choice('history','历史版本（'+n.history.length+'）','history')+
      (ordered && idx>0?choice('earlier','上移一篇','up'):'')+(ordered && idx>=0 && idx<list.length-1?choice('later','下移一篇','down'):'')+
      choice('md','导出 Markdown','import')+choice('html','导出 HTML','import')+
      (n.local?choice('shareNote','允许这篇笔记参与同步','tick'):'')+
      choice('delete','移至回收站','trash','','danger'))
  }
  function typeset() {
    const measure=db.prefs.measure || (db.prefs.wide?'wide':'narrow')
    modal('阅读与排版',
      '<h3>字号</h3><div class="row">'+[15,17,19,21].map(x=>btn('size',x+' px','',x,(db.prefs.size||17)===x?'primary':'')).join('')+'</div>'+
      '<h3>版心宽度</h3><div class="row">'+
        [['narrow','标准'],['wide','加宽'],['full','铺满']].map(([k,t])=>btn('measure',t,'',k,measure===k?'primary':'')).join('')+
      '</div>'+
      checkbox('serif','宋体正文',db.prefs.serif)+
      checkbox('loose','宽松行距',db.prefs.loose)+
      checkbox('showToolbar','顶部编辑工具栏',db.prefs.showToolbar!==false))
  }
  function checkbox(key,text,value,disabled=false) {
    return '<label>'+esc(text)+'<input type="checkbox" data-option="'+key+'" '+(value?'checked':'')+(disabled?' disabled':'')+'></label>'
  }
  let prefs={}, section='', update={}, checking=false, launching=false, cancellingDownload=false, updatePopOpen=false, hasUpdate=false
  let serviceBusy='', feedback='', serviceError='', syncStep='', syncIssues={}, access=''
  const groups={general:['通用','settings'],cloud:['云同步','cloud'],storage:['本机数据','folder'],updates:['应用更新','box']}
  const isWin=()=>host.platform==='windows'
  const panel=$('preferences')
  const updatePop=$('update-pop')
  const inPanel=()=>!panel.hidden
  const isUpdateDownloading=()=>update.host?.status==='downloading'
  const isUpdateDownloaded=()=>update.host?.status==='downloaded'
  function closeUpdatePop() {
    if(!updatePopOpen) return
    updatePopOpen=false
    updatePop.hidden=true
    updatePop.replaceChildren()
    delete updatePop.dataset.layout
    $('updates')?.setAttribute('aria-expanded','false')
  }
  function leaveSettings() {
    if(launching) return
    panel.hidden=true
    panel.replaceChildren()
    document.body.classList.remove('settings-page')
    section=''
    fitAll()
  }
  const scopes=()=>['todos','notes'].filter(activeScope)
  const checkingLabel=()=>{
    const u=update.host||{}, isBundle=u.updateMode==='bundle'
    if(checking) return '正在检查…'
    if(u.status==='downloading') {
      if(u.phase==='backup') return '正在备份…'
      if(u.phase==='extract') return '正在解压…'
      if(u.phase==='launch') return isBundle?'正在重启…':'启动安装…'
      if(u.phase==='verify') return '正在校验…'
      return u.total?Math.min(100,Math.floor(100*(u.received||0)/u.total))+'%':'下载中…'
    }
    if(u.status==='downloaded') return isBundle?'已就绪 · 重启生效':'已就绪 · 重启安装'
    return hasUpdate?(isBundle?'轻量更新':'有新版本'):'当前版本 '+(host.version||'')
  }
  function renderTopUpdatePill() {
    const b=$('updates')
    if(!b) return
    const u=update.host||{}, isBundle=u.updateMode==='bundle'
    if(!isWin()) {
      b.className=hasUpdate?'badge':''
      b.title=hasUpdate?'应用更新 · 发现新版本':'应用更新'
      b.setAttribute('aria-label',b.title)
      panel.querySelector('[data-value="updates"]')?.classList.toggle('badge',hasUpdate)
      return
    }
    const ratio=u.total&&u.received!=null?Math.min(100,Math.floor(100*u.received/u.total)):null
    const modeKey=u.status==='downloading'?(u.phase?'phase:'+u.phase+(isBundle?':b':''):'down'):u.status==='downloaded'?(isBundle?'ready:b':'ready'):hasUpdate?'avail':'idle'
    if(b.dataset.pillMode!==modeKey) {
      b.dataset.pillMode=modeKey
      if(modeKey==='down') {
        b.className='up-pill up-pill-down'
        b.innerHTML=icon('import',14)+'<span id="updates-pct"></span><i id="updates-bar" class="up-pill-bar"></i>'
      } else if(modeKey.startsWith('phase:')) {
        const label=({verify:'校验中',extract:'解压中',backup:'备份中',launch:isBundle?'重启中':'启动中'})[u.phase]||'处理中'
        b.className='up-pill up-pill-down'
        b.innerHTML='<span class="up-spin">'+icon('rotate',13)+'</span><span>'+label+'</span>'
      } else if(modeKey.startsWith('ready')) {
        b.className='up-pill up-pill-ready'
        b.innerHTML=icon('import',14)+'<span>'+(isBundle?'重启生效':'重启安装')+'</span>'
      } else {
        b.className=modeKey==='avail'?'badge':''
        b.innerHTML=icon('box',18)
      }
    }
    if(modeKey==='down') {
      const pctEl=$('updates-pct'), barEl=$('updates-bar')
      if(pctEl) pctEl.textContent=ratio!==null?ratio+'%':'下载中'
      if(barEl) {
        if(ratio!==null) {
          barEl.classList.remove('indet')
          barEl.style.transform='scaleX('+(ratio/100)+')'
        } else {
          barEl.classList.add('indet')
          barEl.style.removeProperty('transform')
        }
      }
    }
    b.title=modeKey==='down'?'应用更新 · 正在下载'+(ratio!==null?' '+ratio+'%':''):modeKey.startsWith('ready')?'应用更新 · 已就绪，点击'+(isBundle?'重启生效':'重启安装'):hasUpdate?'应用更新 · 发现新版本':'应用更新'
    b.setAttribute('aria-label',b.title)
    b.setAttribute('aria-expanded',String(updatePopOpen))
    panel.querySelector('[data-value="updates"]')?.classList.toggle('badge',hasUpdate||modeKey.startsWith('ready'))
  }
  function badge(value) {
    hasUpdate=!!value
    renderTopUpdatePill()
  }
  window.toolboxUpdateAvailable=badge
  // Native peak history, not a "recording" animation. Never imply progress on a stalled input.
  const levels=[0,0,0,0,0]
  window.toolboxRecording=(mode,amplitude)=>{
    const b=$('recorder')
    if(!b || !isAndroid()) return
    const labels={live:'正在录音',wait:'录音暂停',error:'录音异常',busy:'录音处理中'}
    b.dataset.mode=mode
    b.setAttribute('aria-label',labels[mode]||'录音')
    levels.shift()
    levels.push(Math.min(1,Math.max(0,amplitude)))
    b.querySelectorAll('path').forEach((p,i)=>{
      p.style.transform=mode==='live'?'scaleY('+(0.22+levels[i]*1.05)+')':''
    })
  }
  function syncLabel() {
    if(saveError) return '本机保存失败'
    if(syncBusy) return syncStep||'正在同步…'
    if(syncError) return '同步待重试'
    if(!host.account) return '未连接 Google Drive'
    const active=scopes()
    if(!active.length) return '未开启同步'
    if(active.some(s=>!db.cloud[s+'VerifiedAt'])) return '等待云端核对'
    const stats=active.map(s=>M.scopeSummary(db,s,true,true))
    if(!stats.some(x=>x.hasContent)) return stats.some(x=>x.excluded)?'只有本机记录':'暂无同步内容'
    return stats.some(x=>x.excluded)?'已核对参与同步的记录':'已与云端核对'
  }
  function refreshPanel() {
    status()
    if(updatePopOpen) syncUpdateViews()
    if(inPanel() && section==='updates') { syncUpdateViews(); return }
    if(inPanel() && (section==='cloud' || !syncBusy || serviceBusy || launching)) settings(section,true)
  }
  function groupButton(key) {
    const [label,i]=groups[key]
    return '<button data-act="panel" data-value="'+key+'" class="section'+(key==='updates' && hasUpdate?' badge':'')+'" aria-current="'+(key===section)+'">'+icon(i,17)+label+
      '<span class="fill"></span><small>'+esc(({general:({dark:'深色',light:'浅色'})[db.prefs.theme]||'跟随系统',cloud:syncLabel(),storage:'备份与恢复',updates:checkingLabel()})[key])+'</small>'+icon('next',15)+'</button>'
  }
  const item=(label,hint,control)=>'<div class="pref-line"><div><strong>'+label+'</strong>'+(hint?'<small>'+esc(hint)+'</small>':'')+'</div>'+control+'</div>'
  const toggle=(key,title,hint,on,disabled)=>'<label class="pref-line"><span><strong>'+title+'</strong><small>'+esc(hint)+'</small></span><input role="switch" type="checkbox" data-option="'+key+'" '+(on?'checked ':'')+(disabled?'disabled':'')+'></label>'
  const command=(act,label,primary=false,disabled=false)=>'<button data-act="'+act+'" class="'+(primary?'primary':'secondary')+'" '+(disabled?'disabled':'')+'>'+label+'</button>'
  function generalPage() {
    const themePicker='<div class="appearance">'+['system','light','dark'].map((key,i)=>
      '<button data-act="theme" data-value="'+key+'" aria-pressed="'+((db.prefs.theme||'system')===key)+'">'+
      '<i class="theme-sample '+key+'"><i></i></i>'+['跟随系统','浅色','深色'][i]+'</button>').join('')+'</div>'
    return '<h3>外观</h3>'+themePicker+(isWin()?
      '<h3>启动与快捷键</h3><div class="pref-list">'+toggle('auto','开机自启','登录 Windows 后启动 Toolbox',prefs.startOnLogin,!!serviceBusy)+
      item('全局唤起',prefs.registered===false?'快捷键已被占用，请重新设置':'点击右侧后按下新的组合键','<button id="shortcut" class="secondary" aria-label="录制唤起快捷键">'+esc(prefs.accelerator||'设置快捷键')+'</button>')+
      item('全屏','切换窗口与全屏模式','<kbd>F11</kbd>')+'</div>':
      (() => {
        const d=alarmDiag||{}
        const readyTag='<span class="pref-ok">'+icon('tick',15)+'</span>'
        const checkBtn=(ok,target,label='去开启')=>ok?readyTag:'<button data-act="alarmSettingTarget" data-value="'+target+'" class="secondary">'+label+'</button>'
        return '<h3>闹钟强提醒与直达权限</h3><div class="pref-list">'+
          item('通知与精确闹钟',d.notifications===false?'未开启通知权限':d.exact===false?'未开启精确闹钟权限，可能延迟响铃':'已允许通知和准时响铃',checkBtn(d.notifications!==false && d.exact!==false,d.notifications===false?'notifications':'exact'))+
          item('强提醒顶部横幅',d.strong===false?'渠道优先级不足，亮屏可能不弹横幅':'已开启高优先级横幅，亮屏可直接点「完成」',checkBtn(d.strong!==false,'strong'))+
          item('锁屏全屏闹钟',d.fullscreen===false?'Android 14+ 需授权全屏通知才能在锁屏直弹':'熄屏/锁屏到点自动亮屏弹出闹钟',checkBtn(d.fullscreen!==false,'fullscreen'))+
          (d.overlayGranted
            ? toggle('alarmOverlay','亮屏悬浮闹钟卡','刷其他 App 时顶部直接悬浮卡片，免下拉通知栏一键完成',d.overlayEnabled!==false,false)
            : item('亮屏悬浮闹钟卡（推荐）','授权悬浮窗后，亮屏刷其他 App 直接顶部弹窗，彻底告别下拉通知栏',checkBtn(false,'overlay','去授权')))+
          item('闹钟音量',d.volumeOk===false?'当前闹钟音量为 0，响铃将无声':'当前闹钟音量 '+(d.alarmVolume??'正常'),checkBtn(d.volumeOk!==false,'volume','去调高'))+
          toggle('lockScreenTitle','锁屏直接显示待办标题','默认开启，锁屏响铃即可看清任务并一步完成；关闭则隐藏正文',d.lockScreenShowTitle!==false,false)+
          item('试响自测','3 秒后触发一次演示强提醒（不会改动真实待办），可锁屏或切桌面测试弹出效果',command('alarmTest','3 秒后试响'))+
          '</div>'
      })())
  }
  function cloudPage() {
    if(!host.account) return '<div class="feature">'+icon('cloud',32)+'<h3>Google Drive</h3><p>连接后可单独选择同步待办或笔记。关闭同步不会移除已有的云端副本。</p>'+
      command('login',serviceBusy?'连接中…':'连接 Google Drive',true,!!serviceBusy)+'</div>'
    const busy=syncBusy || !!serviceBusy
    const line=(key,label)=>{
      const on=activeScope(key), issue=syncIssues[key]
      const at=on && !issue && !syncBusy && !saveError && db.cloud[key+'VerifiedAt']
      const {detail,restricted,excluded,hasContent}=M.scopeSummary(db,key,on,!!at)
      const result=on && (issue || (at && hasContent?'上次核对 '+date(at):''))
      const tasks=key==='todos'
      const include=on && excluded>0
      return '<div class="sync-scope">'+toggle(key,label,detail,on,busy)+
        (result?'<small class="'+(issue?'danger':'')+'">'+esc(result)+'</small>':'')+
        (include?'<div class="sync-import"><strong>仅本机 · '+esc(restricted)+'</strong>'+
          '<small>'+(tasks?'将这些记录（含旧版遮挡内容）与当前账号合并，不改变笔记设置。':'可单篇允许同步，或在这里管理全部本机笔记和附件。')+'</small>'+
          command(tasks?'includeTodos':'reviewNotes',serviceBusy==='share'?'正在备份…':tasks?'备份并同步本机待办':'管理笔记同步范围',tasks,busy)+'</div>':'')+'</div>'
    }
    return '<div class="pref-list">'+item(esc(host.email||'Google Drive'),'账号核对码 '+host.account.slice(0,10),command('disconnect','断开',false,busy))+'</div>'+
      '<h3>同步内容</h3><div class="pref-list">'+line('todos','待办')+line('notes','笔记')+'</div>'+
      '<p class="quiet">请确认两台设备显示相同的账号核对码。仅本机记录需分别允许同步。</p>'+
      '<div class="sync-footer"><span role="status">'+esc(syncError?syncLabel():scopes().length?'已开启自动同步':'未开启同步')+'</span>'+(syncError?command('sync','重试',false,busy):'')+'</div>'
  }
  function storagePage() {
    const busy=!!serviceBusy||syncBusy
    return '<h3>备份与恢复</h3><div class="pref-list">'+
      item('完整备份',db.prefs.backupAt?'上次导出 '+date(db.prefs.backupAt):'包含待办、笔记、附件和历史版本',command('backup',serviceBusy==='backup'?'导出中…':'导出备份',true,busy))+
      item('从备份恢复','替换本机内容并关闭同步',command('restore','恢复…',false,busy))+'</div>'+
      '<h3>资料管理</h3><div class="pref-list">'+item('整理旧版记录','查看迁移清单，补充未导入的资料',command('migration','查看',false,busy))+
      (isWin()?item('本机资料目录','请勿在运行时修改数据文件',command('openData','打开目录')):'')+'</div>'
  }
  function formatNotesHtml(raw) {
    if(!raw) return ''
    const out=[]
    let inList=false
    const closeList=()=>{if(inList){out.push('</ul>');inList=false}}
    for(const line of raw.slice(0,6500).split('\n')) {
      const trimmed=line.trim()
      if(!trimmed) { closeList(); continue }
      if(/^#+/.test(trimmed)) {
        closeList()
        out.push('<h4>'+esc(trimmed.replace(/^#+\s*/,'').replaceAll('**',''))+'</h4>')
      } else if(/^[-*•]\s+/.test(trimmed)) {
        if(!inList){out.push('<ul>');inList=true}
        out.push('<li>'+esc(trimmed.replace(/^[-*•]\s+/,'').replaceAll('**',''))+'</li>')
      } else {
        closeList()
        out.push('<p>'+esc(trimmed.replaceAll('**',''))+'</p>')
      }
    }
    closeList()
    return out.length?'<div class="up-notes">'+out.join('')+'</div>':''
  }
  function formatSpeed(bps) {
    if(!bps || bps<=0) return ''
    if(bps>=1048576) return (bps/1048576).toFixed(1)+' MB/s'
    if(bps>=1024) return Math.round(bps/1024)+' KB/s'
    return Math.round(bps)+' B/s'
  }
  function formatEta(sec) {
    if(sec==null || !Number.isFinite(sec)) return ''
    if(sec<60) return '约 '+Math.max(1,Math.round(sec))+' 秒'
    const m=Math.floor(sec/60), s=Math.round(sec%60)
    return '约 '+m+' 分'+(s?' '+s+' 秒':'')
  }
  function formatSize(bytes) {
    if(!bytes || bytes<=0) return '0 KB'
    if(bytes>=1048576) return (bytes/1048576).toFixed(1)+' MB'
    return Math.max(1,Math.round(bytes/1024))+' KB'
  }
  function patchUpdateMetrics(container) {
    if(!container) return
    const u=update.host||{}, isBundle=u.updateMode==='bundle'
    const fill=container.querySelector('[data-up-fill]')
    const bytesEl=container.querySelector('[data-up-bytes]')
    const speedEl=container.querySelector('[data-up-speed]')
    if(!fill || !bytesEl || !speedEl) return
    const phaseText=({
      verify:isBundle?'正在核验 Ed25519 签名与摘要…':'正在核验 SHA-512 摘要…',
      extract:'正在校验并解压轻量更新包…',
      backup:'正在备份本机资料…',
      launch:isBundle?'正在重启以应用轻量更新…':'正在启动安装程序…',
    })[u.phase]
    if(phaseText) {
      fill.classList.add('indet')
      fill.style.removeProperty('transform')
      bytesEl.textContent=phaseText
      speedEl.textContent='请勿关闭窗口'
      return
    }
    const ratio=u.total && u.received!=null ? Math.min(1, u.received/u.total) : null
    if(ratio!==null) {
      fill.classList.remove('indet')
      fill.style.transform='scaleX('+ratio+')'
      bytesEl.textContent=formatSize(u.received)+' / '+formatSize(u.total)+' · '+Math.floor(ratio*100)+'%'
    } else {
      fill.classList.add('indet')
      fill.style.removeProperty('transform')
      bytesEl.textContent=u.received?'已下载 '+formatSize(u.received):'正在连接下载服务…'
    }
    const spd=formatSpeed(u.speedBps), eta=formatEta(u.etaSeconds)
    speedEl.textContent=[spd,eta].filter(Boolean).join(' · ')
  }
  function updateLayoutKey(popover) {
    const u=update.host||{}
    return [
      popover?'pop':'page', checking?1:0, u.status||'idle', u.phase||'',
      u.isNewer?1:0, u.latestVersion||'', u.updateMode||'', u.fallbackReason||'',
      u.assetUrl?1:0, u.error||'', cancellingDownload?1:0, launching?1:0,
      serviceBusy||'', prefs.updateRepo||'', update.checkedAt?date(update.checkedAt):'', feedback||'', serviceError||'',
    ].join('|')
  }
  function buildUpdateCardHtml(popover) {
    const u=update.host||{}, newer=!!u.isNewer, isBundle=u.updateMode==='bundle'
    const downloading=u.status==='downloading', downloaded=u.status==='downloaded', ready=u.status==='ready'
    const phase=u.phase
    const badgeInfo=checking?['检查中…','']:downloading?[({verify:'校验中',extract:'解压中',backup:'备份中',launch:isBundle?'重启中':'启动中'})[phase]||'下载中','warm']:downloaded?['已就绪','ok']:ready?[isBundle?'重启生效':'启动安装','ok']:newer&&u.error?['更新未完成','err']:newer?[isBundle?'轻量更新':'有新版本','warm']:u.error?['检查失败','err']:u.latestVersion?['已是最新','ok']:['应用更新','']
    const verHtml=newer && u.latestVersion
      ?'<code>v'+esc(host.version)+'</code><span>→</span><code>v'+esc(u.latestVersion)+'</code>'+(u.total?'<span>· '+esc(formatSize(u.total))+'</span>':'')
      :'<code>v'+esc(host.version)+'</code>'
    const checkedHtml=update.checkedAt?'<span>· '+esc(date(update.checkedAt))+'</span>':''
    let stepsHtml=''
    if(downloading || downloaded || ready) {
      const s1=downloading && !phase?'cur':'done'
      const s2=downloading && (phase==='verify'||phase==='extract')?'cur':(downloaded || ready || phase==='backup' || phase==='launch')?'done':''
      const s3=phase==='backup'?'cur':(ready || phase==='launch')?'done':''
      const s4=(phase==='launch' || ready)?'cur':''
      stepsHtml='<div class="up-steps">'+
        '<div class="up-step '+s1+'"><i></i>下载</div>'+
        '<div class="up-step '+s2+'"><i></i>校验</div>'+
        '<div class="up-step '+s3+'"><i></i>备份</div>'+
        '<div class="up-step '+s4+'"><i></i>'+(isBundle?'重启':'安装')+'</div></div>'
    }
    const progHtml=downloading
      ?'<div class="up-prog-box" role="status"><div class="up-track"><div class="up-fill" data-up-fill></div></div><div class="up-prog-meta"><strong data-up-bytes></strong><span data-up-speed></span></div></div>'
      :downloaded
      ?'<div class="up-banner ok" role="status">'+(isBundle?'轻量更新包已通过 Ed25519 签名与 SHA-512 校验。重启前将自动保存并备份本机资料，启动异常将自动回滚。':'安装包已下载并通过 SHA-512 校验。重启前将自动保存并备份本机资料。')+'</div>'
      :''
    const fallbackHtml=(!isBundle && u.fallbackReason && newer && !downloading && !downloaded && !ready)
      ?'<div class="up-hint">'+esc(u.fallbackReason)+'</div>'
      :''
    const errText=u.error?(u.error==='fetch failed'?'无法连接更新服务，请检查网络后重试。':u.error):''
    const errHtml=errText?'<div class="up-banner danger" role="alert">'+esc(errText)+'</div>':''
    const notesBlock=formatNotesHtml(u.notes)
    const notesHtml=notesBlock?(newer?notesBlock:'<details class="up-details"><summary>版本说明</summary>'+notesBlock+'</details>'):''
    let actsHtml=''
    if(downloading && !phase) {
      const bgBtn=popover
        ?'<button type="button" data-act="closeUpdatePop" class="up-btn up-btn-sec">后台下载，继续工作</button>'
        :'<button type="button" data-act="leaveSettings" class="up-btn up-btn-sec">返回工作区（后台下载）</button>'
      actsHtml=bgBtn+'<span class="fill"></span><button type="button" data-act="cancelDownload" class="up-btn up-btn-cancel" '+(cancellingDownload?'disabled':'')+'>'+(cancellingDownload?'正在取消…':'取消下载')+'</button>'
    } else if(downloading && phase) {
      actsHtml='<span class="up-hint">'+(isBundle?'安全校验与备份阶段不可中断，完成后将自动重启应用…':'安全校验与备份阶段不可中断，完成后将自动启动安装程序…')+'</span>'
    } else if(downloaded) {
      actsHtml='<button type="button" data-act="launchUpdate" class="up-btn up-btn-warm" '+(launching?'disabled':'')+'>'+icon('import',14)+(launching?'正在准备…':(isBundle?'立即备份并重启生效':'立即备份并重启安装'))+'</button>'+
        (popover?'<button type="button" data-act="closeUpdatePop" class="up-btn up-btn-ghost" '+(launching?'disabled':'')+'>稍后</button>':
          '<button type="button" data-act="checkUpdate" class="up-btn up-btn-sec" '+(checking||launching?'disabled':'')+'>'+icon('rotate',13)+'重新检查</button>')
    } else if(newer) {
      const actionLabel=u.assetUrl?(isBundle?'轻量更新':'下载并更新'):'打开发布页'
      actsHtml='<button type="button" data-act="installUpdate" class="up-btn up-btn-warm" '+(checking||launching?'disabled':'')+'>'+icon('import',14)+actionLabel+'</button>'+
        '<button type="button" data-act="checkUpdate" class="up-btn up-btn-sec" '+(checking||launching?'disabled':'')+'>'+(checking?'<span class="up-spin">'+icon('rotate',13)+'</span>':icon('rotate',13))+(checking?'检查中…':'重新检查')+'</button>'
    } else {
      actsHtml='<button type="button" data-act="checkUpdate" class="up-btn up-btn-sec" '+(checking||launching?'disabled':'')+'>'+(checking?'<span class="up-spin">'+icon('rotate',13)+'</span>':icon('rotate',13))+(checking?'正在检查…':u.error?'重新检查':'检查更新')+'</button>'
    }
    const repo=prefs.updateRepo||'haaharden/toolbox-desktop'
    const repoHtml=(downloading || launching)?'':
      '<details class="up-details"><summary>更新源　<code>'+esc(repo)+'</code></summary>'+
      '<div class="up-repo-edit"><input id="repo" aria-label="GitHub 更新源" spellcheck="false" maxlength="160" value="'+esc(repo)+'">'+
      '<button type="button" data-act="saveRepo" class="up-btn up-btn-sec" '+(checking||!!serviceBusy?'disabled':'')+'>保存</button></div>'+
      '<button type="button" data-act="defaultRepo" class="up-btn up-btn-ghost" '+(checking||!!serviceBusy?'disabled':'')+'>恢复默认</button></details>'
    const noteStatus=(serviceError||feedback)?'<div class="up-hint '+(serviceError?'danger':'')+'" role="status">'+esc(serviceError||feedback)+'</div>':''
    return '<div class="up-card">'+
      '<div class="up-head">'+
        '<div class="up-ico">'+icon('box',20)+'</div>'+
        '<div class="up-meta-col">'+
          '<div class="up-title-row"><span class="up-title">Toolbox 桌面端更新</span><span class="up-badge '+badgeInfo[1]+'">'+esc(badgeInfo[0])+'</span></div>'+
          '<div class="up-ver">'+verHtml+checkedHtml+'</div>'+
        '</div>'+
        (popover?'<button type="button" data-act="closeUpdatePop" class="up-close" aria-label="关闭更新面板" title="关闭" '+(launching?'disabled':'')+'>'+icon('close',15)+'</button>':'')+
      '</div>'+
      stepsHtml+progHtml+fallbackHtml+errHtml+notesHtml+
      '<div class="up-acts">'+actsHtml+'</div>'+
      noteStatus+repoHtml+
    '</div>'
  }
  function renderUpdateSurface(container, popover, force=false) {
    if(!container) return
    const key=updateLayoutKey(popover)
    if(force || container.dataset.layout!==key) {
      const repoInput=container.querySelector('#repo')
      const repoOpen=repoInput?.closest('details')?.open
      const repoDraft=repoOpen?repoInput.value:null
      container.dataset.layout=key
      container.innerHTML=buildUpdateCardHtml(popover)
      if(repoDraft!==null && !feedback) {
        const nextRepo=container.querySelector('#repo')
        if(nextRepo) { nextRepo.closest('details').open=true; nextRepo.value=repoDraft }
      }
    }
    patchUpdateMetrics(container)
  }
  function syncUpdateViews(force=false) {
    renderTopUpdatePill()
    if(updatePopOpen) renderUpdateSurface(updatePop, true, force)
    const inline=inPanel() && section==='updates' ? $('update-inline') : null
    if(inline) renderUpdateSurface(inline, false, force)
    const navSmall=panel.querySelector('[data-value="updates"] small')
    if(navSmall) navSmall.textContent=checkingLabel()
  }
  function applyUpdateSnapshot(snap) {
    if(!snap || typeof snap!=='object') return
    update=snap
    checking=!!snap.checking
    hasUpdate=!!snap.host?.isNewer
    if(snap.host?.status!=='downloading') cancellingDownload=false
    syncUpdateViews()
  }
  function updatePage() {
    return '<div id="update-inline" class="up-card-wrap"></div>'
  }
  function settings(next=mobile.matches?'':'general',refresh=false) {
    cancelSlide()
    closeUpdatePop()
    if(!refresh) {
      feedback='';serviceError='';menu(false)
      if(mode==='notes'&&shelf.busy()) {shelf.hide();shelf.clear();renderLibrary()}
    }
    if(!mobile.matches && !next) next='general'
    section=next
    const focus=panel.contains(document.activeElement)?document.activeElement:null
    const repoDraft=refresh && $('repo')?.closest('details').open?$('repo').value:null
    const oldTop=refresh?$('pref-content')?.scrollTop:0
    const nav=Object.keys(groups).map(groupButton).join('')
    const title=groups[next]?.[0]||'设置'
    const body=({general:generalPage,cloud:cloudPage,storage:storagePage,updates:updatePage})[next]?.()||nav
    document.body.classList.add('settings-page')
    panel.hidden=false
    panel.innerHTML='<div id="control"><nav>'+btn('leaveSettings','返回','back')+'<h2>设置</h2>'+nav+'</nav><section><div class="panel-top">'+
      (next?btn('panel','返回设置','back'):btn('leaveSettings','返回','back'))+'<h2>'+title+'</h2>'+'</div>'+
      '<div id="pref-content">'+body+(next==='updates'?'':'<p role="status" class="'+(serviceError?'danger':'quiet')+'">'+esc(serviceError||feedback)+'</p>')+'</div></section></div>'
    if(next==='updates') renderUpdateSurface($('update-inline'), false, true)
    $('pref-content').scrollTop=oldTop||0
    if(refresh && focus?.dataset.option) panel.querySelector('[data-option="'+focus.dataset.option+'"]')?.focus({preventScroll:true})
    if($('shortcut')) $('shortcut').onclick=recordKey
    if(repoDraft!==null && $('repo') && !feedback) {
      $('repo').closest('details').open=true
      $('repo').value=repoDraft
    }
    if(launching) for(const el of panel.querySelectorAll('button')) el.disabled=true
  }
  function recordKey(e) {
    const field=e.currentTarget
    field.textContent='按下组合键…'
    field.onblur=()=>{field.onkeydown=null;field.textContent=prefs.accelerator}
    field.onkeydown=ev=>{
      if(ev.key==='Tab') return
      ev.preventDefault();ev.stopPropagation()
      if(ev.key==='Escape') {field.blur();return}
      if(!ev.altKey && !ev.ctrlKey) return
      const key=ev.code.match(/^(?:Key|Digit)([A-Z0-9])$/)?.[1] || (/^F([1-9]|1[0-2])$/.test(ev.key)?ev.key:'')
      if(!key) {field.textContent='Ctrl / Alt + 字母或数字';return}
      const accelerator=[ev.ctrlKey?'Ctrl':'',ev.altKey?'Alt':'',ev.shiftKey?'Shift':'',key].filter(Boolean).join('+')
      field.blur()
      configure({accelerator})
    }
  }
  async function configure(patch) {
    if(serviceBusy) return
    serviceBusy='settings'
    try {
      const old=prefs.updateRepo
      prefs=await call('configure',patch)
      feedback=patch.updateRepo && prefs.updateRepo!==patch.updateRepo?'已取消更改':'已保存'
      serviceError=''
      if(old!==prefs.updateRepo) {update={};badge(false);await checkUpdate()}
    }
    catch(e) {serviceError=e.message}
    finally {serviceBusy='';refreshPanel()}
  }
  async function checkUpdate() {
    if(checking || launching || isUpdateDownloading() || !isWin()) return
    if(section==='updates' || updatePopOpen) feedback=serviceError=''
    checking=true
    syncUpdateViews()
    try {
      const result=await call('checkUpdate')
      applyUpdateSnapshot(result)
    } catch(e) {
      update={host:{...(update.host||{}),status:'error',error:e.message}}
      hasUpdate=false
    } finally {
      checking=false
      syncUpdateViews()
    }
  }
  async function openUpdates(inSettings=false) {
    if(!isWin()) {await flush();await call('updates');return}
    if(inSettings || inPanel()) {
      settings('updates')
    } else {
      menu(false)
      if(updatePopOpen) { closeUpdatePop(); return }
      feedback='';serviceError=''
      updatePopOpen=true
      updatePop.hidden=false
      syncUpdateViews(true)
    }
    if(!isUpdateDownloading() && !isUpdateDownloaded() && (!update.checkedAt || update.host?.error || Date.now()-update.checkedAt>900000)) {
      await checkUpdate()
    }
  }
  async function startLaunchUpdate() {
    if(launching || !update.host?.isNewer || update.host.status!=='downloaded') return
    launching=true
    clearTimeout(syncTimer)
    feedback=serviceError=''
    syncUpdateViews()
    if(inPanel()) for(const el of panel.querySelectorAll('button')) el.disabled=true
    let failed=false
    try {
      await flush()
      const result=await call('launchUpdate',{version:update.host.latestVersion})
      if(result) applyUpdateSnapshot(result)
    } catch(e) {
      failed=true
      update.host={...(update.host||{}),status:'error',phase:undefined,error:e.message}
    } finally {
      launching=false
      syncUpdateViews(true)
      if(inPanel()) for(const el of panel.querySelectorAll('button')) el.disabled=false
      if(failed) scheduleSync(1500)
    }
  }
  async function installUpdate() {
    if(checking || launching || isUpdateDownloading() || !update.host?.isNewer) return
    if(isUpdateDownloaded()) { await startLaunchUpdate(); return }
    feedback=serviceError=''
    cancellingDownload=false
    const version=update.host.latestVersion
    const hasAsset=!!update.host.assetUrl
    try {
      const result=await call('downloadUpdate',{version})
      if(result) applyUpdateSnapshot(result)
      if(hasAsset && update.host?.status==='idle' && !update.host?.error) {
        feedback='已取消下载'
        syncUpdateViews()
        return
      }
      if(update.host?.status==='downloaded') {
        const watching=updatePopOpen || (inPanel() && section==='updates')
        if(watching) {
          await startLaunchUpdate()
        } else {
          toast('v'+version+' 已下载并校验完成',()=>run(startLaunchUpdate),update.host?.updateMode==='bundle'?'重启生效':'重启安装')
        }
      }
    } catch(e) {
      update.host={...(update.host||{}),status:'error',phase:undefined,error:e.message}
    } finally {
      cancellingDownload=false
      syncUpdateViews()
    }
  }
  async function paintWindow() {
    const state=await call('window',{action:'state'})
    $('window-tools').innerHTML=btn('fullscreen',state.fullscreen?'退出全屏 (F11)':'全屏 (F11)',state.fullscreen?'shrink':'expand')+
      btn('minimize','最小化','minimize')+btn('maximize',state.maximized?'还原':'最大化',state.maximized?'restore':'maximize')+btn('close','关闭','close')
    $('window-tools').querySelector('[data-act=maximize]').disabled=state.fullscreen
  }
  function scheduleSync(ms=2800) {
    clearTimeout(syncTimer)
    if(activeScope('todos') || activeScope('notes')) syncTimer=setTimeout(()=>run(()=>sync(false)),ms)
  }
  async function sync(manual,only) {
    if(syncBusy || frozen || reading || launching || serviceBusy || nativeEdit) {
      if(!manual) scheduleSync(3500)
      return
    }
    if(!manual && (dialog.open || document.hidden)) {
      if(!document.hidden) scheduleSync(8000)
      return
    }
    const scopes=['todos','notes'].filter(key=>activeScope(key) && (!only || only===key))
    if(!scopes.length) {
      if(manual) toast('请先选择同步栏目')
      return
    }
    syncBusy=true
    for(const key of scopes) delete syncIssues[key]
    refreshPanel()
    try {
      for(const scope of scopes) {
        if(launching) return
        try {
          await flush()
          if(launching) return
          syncStep=scope==='todos'?'正在同步待办…':'正在同步笔记…'
          refreshPanel()
          const request={scope,account:host.account}
          const heads=await call('pull',request)
          if(!activeScope(scope) || host.account!==request.account || frozen || launching) return
          // Keep editing uninterrupted while the network is in flight.
          if(dialog.open || nativeEdit || (scope==='notes'&&shelf.busy())) {scheduleSync(8000);return}
          let source=db
          if(scope==='notes' && isAndroid()) {
            const stamp=version
            if(persisted!==stamp) {scheduleSync(3500);return}
            const notes=await M.compactSavedNotes(db.notes)
            if(version!==stamp || !activeScope(scope) || host.account!==request.account || frozen || launching ||
                dialog.open || nativeEdit || shelf.busy()) {scheduleSync(3500);return}
            source={...db,notes}
          }
          const before=M.project(db,scope)
          const next=M.merge(source,scope,heads)
          const projected=M.project(next,scope)
          const json=JSON.stringify(projected)
          if(json!==JSON.stringify(before)) {
            delete db.cloud[scope+'VerifiedAt']
            // Never recreate the active input while the user types or composes.
            // A purely local change can still be published with the caret in place.
            if(document.activeElement?.closest(scope==='notes'?'#page':'.task') || document.querySelector('[data-ui-popover],.te-dialog[open]')) {
              scheduleSync(8000)
              return
            }
            const top=$('paper')?.scrollTop||0
            if(scope==='notes') capture()
            db=next
            invalidateKnowledge()
            shelf.invalidate()
            undo=null
            $('toast').hidden=true
            change(false)
            if(scope==='notes') {
              const previous=selected, read=Boolean($('desk')?.classList.contains('reading'))
              if(folder!==':trash' && !currentFolder()) folder=':all'
              if(!current() || !!current().deleted!==inTrash()) selected=visibleNotes()[0]?.id
              if(!inTrash()&&current()) {
                folder=current().folder||':all'
                if(!currentFolder()) folder=':all'
              }
              renderLibrary()
              if(mode==='notes') {
                workbench.refreshAfterDataChange(selected)
                if(previous===selected && $('paper')) {
                  $('paper').scrollTop=top
                  if(read && current() && !current().deleted) setReading(true)
                }
              } else {
                workbench.destroyAll()
                $('wb-canvas').innerHTML='<article id="page"></article>'
              }
            } else {
              renderTasks()
              workbench.refreshAllTodosViews()
            }
            await flush()
            if(launching) return
          }
          if(!M.matchesRemote(projected,heads)) {
            if(launching) return
            await call('push',{...request,state:projected})
            if(launching) return
            syncStep=scope==='todos'?'正在核对云端待办…':'正在核对云端笔记…'
            refreshPanel()
            const confirmed=await call('pull',request)
            if(launching) return
            if(!M.matchesRemote(projected,confirmed)) {
              scheduleSync(8000)
              throw Error('云端版本尚未一致，将自动重试')
            }
          }
          if(!activeScope(scope) || host.account!==request.account || frozen || launching) return
          if(json!==JSON.stringify(M.project(db,scope))) {
            scheduleSync(3500)
            throw Error('本机有新修改，将自动重试')
          }
          db.cloud[scope+'VerifiedAt']=Date.now()
          change(false)
          await flush()
        } catch(e) {
          if(launching) return
          delete db.cloud[scope+'VerifiedAt']
          syncIssues[scope]=e?.message||String(e)
          change(false)
        }
      }
    } finally {
      if(!launching) syncError=Object.values(syncIssues).join('。')
      syncBusy=false
      syncStep=''
      refreshPanel()
    }
    if(!launching && manual && !inPanel()) toast(syncError?'同步待重试，请查看云同步':syncLabel())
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
  let migrationLoader=null
  function ensureMigration() {
    if(globalThis.ToolboxMigration) return Promise.resolve(globalThis.ToolboxMigration)
    return migrationLoader ??= new Promise((resolve,reject)=>{
      const s=document.createElement('script')
      s.src='migration.js'
      s.onload=()=>{
        if(globalThis.ToolboxMigration) resolve(globalThis.ToolboxMigration)
        else { migrationLoader=null; reject(Error('迁移模块未能载入')) }
      }
      s.onerror=()=>{ migrationLoader=null; reject(Error('迁移模块未能载入')) }
      document.head.append(s)
    })
  }
  async function prepareImport(automatic,scopes) {
    if(syncBusy) throw Error('正在同步，请稍后再整理旧记录')
    if(!automatic) modal('整理旧版记录','<p>正在核对'+(scopes.length?'旧版云端和':'')+'本机旧文件…</p>')
    const [migrationApi,files]=await Promise.all([ensureMigration(),call('legacy')])
    if(scopes.length) {
      const cloudFiles=await call('legacyCloud',{account:host.account,scopes})
      for(const [name,doc] of Object.entries(cloudFiles)) {
        if(!name.startsWith('Toolbox-v1-') || !scopes.includes(doc?.scope)) throw Error('云端旧文件与所选分组不符')
        files[name]=doc
      }
    }
    let processed=0
    if(automatic) stage('正在整理旧版记录…')
    const data=await migrationApi.convert(files,path=>{
      if(automatic) stage('正在核验第 '+(++processed)+' 个附件…')
      return call('legacyFile',{path})
    })
    imported=data
    const {summary,state}=M.migrate(db,data)
    const count=summary.notes+summary.todos+summary.folders
    if(automatic) {
      if(!data.warnings.length && !data.manifest.some(r=>r.state==='error')) {
        stage('正在保存迁移结果…')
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
      '<p class="quiet">保留旧文件。导入后，原来遮挡的内容将可见。新记录先留在本机，保留待办的时间与重复安排。</p>'+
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
    blank=null;draftReturnId=null;returnId=null;shelf.reset()
    undo=null;$('toast').hidden=true
    const p=db.prefs
    document.body.classList.toggle('android',isAndroid())
    $('recorder').hidden=!(isAndroid() || isWin())
    if(isWin()) $('recorder').setAttribute('aria-label','录音归档')
    $('capture').value=p.draft || ''
    $('compose').setAttribute('aria-label','添加待办')
    $('quick').hidden=isAndroid() || !$('capture').value
    $('capture').placeholder='输入待办，Enter 立即添加…'
    $('query').value=''
    folder=p.folder || ':all'
    selected=p.selected
    if(!current() || !!current().deleted!==(folder===':trash')) selected=visibleNotes()[0]?.id
    if(!inTrash()) folder=current()?.folder || currentFolder()?.id || ':all'
    if(!p.treeReady) {
      p.treeReady=true
      p.folded=live(db.folders).map(f=>f.id)
      if(current() && !current().deleted) folder=current().folder||':all'
    }
    reveal(current()?.folder)
    mode=null
    theme()
    toggleRail(!mobile.matches)
    invalidateKnowledge()
    workbench.hydrate(selected)
    $('wb-canvas').innerHTML='<article id="page"></article>'
    resetDraft()
    const draft=p.draftSchedule
    if($('capture').value.trim() && draft && (draft.day===null || M.validDay(draft.day)) &&
      (draft.time==='' || M.validClock(draft.time))) {
      draftDay=draft.day
      draftCycle=M.rule(draft.cycle,draftDay)
      $('alarmTime').value=draft.time
      customTime=true
    }
    switchMode(p.mode==='notes'?'notes':'todos')
  }
  async function transfer(act) {
    if(syncBusy || reading || serviceBusy) return
    serviceBusy=act
    serviceError=feedback=''
    refreshPanel()
    try {
      await flush()
      if(act==='backup') {
        if(await call('backup')) {
          db.prefs.backupAt=Date.now()
          change(false)
          feedback='已导出完整备份'
        } else feedback='已取消导出'
      } else if(act==='restore') {
        const raw=await call('restore')
        if(!raw) return
        const next=M.open(raw)
        next.cloud={}
        delete next.prefs.backupAt
        const count=rows=>rows.filter(r=>!r.deleted).length
        if(inPanel()) {
          ask('确认恢复这份备份？','备份包含 '+count(next.todos)+' 条待办和 '+count(next.notes)+' 篇笔记。恢复会替换本机内容并关闭同步。请先导出当前资料。','applyBackup','替换并恢复')
          restoreDraft=next
        }
      } else if(act==='applyBackup' && restoreDraft) {
        const next=restoreDraft
        frozen=true
        document.body.inert=true
        try { if(await call('save',{state:next})===false) throw Error('恢复失败，未能写入本机') } finally { frozen=false;document.body.inert=false }
        restoreDraft=null
        syncError='';syncIssues={}
        dialog.close()
        hydrate(next)
        toast('已恢复到本机，同步已关闭')
      } else if(act==='login' || act==='logout') {
        const old=host.account
        await call(act)
        host=await call('status')
        if(old!==host.account) {
          db.cloud={}
          syncError='';syncIssues={}
          change(false)
          await flush()
        }
        if(act==='logout') {dialog.close();if(inPanel()) settings('cloud')}
      }
      if(feedback && !inPanel()) toast(feedback)
    } catch(e) {
      if(!inPanel() || dialog.open) throw e
      serviceError=e.message
    } finally {serviceBusy='';refreshPanel()}
  }
  async function shareLocal(scope) {
    if(syncBusy || serviceBusy || reading || frozen || launching) return
    serviceBusy='share'
    serviceError=feedback=''
    refreshPanel()
    try {
      await flush()
      if(await call('beforeShare')!==true) throw Error('未能创建本机备份')
      M.includeLocal(db,scope)
      change(false)
      await flush()
    } finally {
      serviceBusy=''
      refreshPanel()
    }
    dialog.close()
    if(activeScope(scope)) await sync(true,scope)
    else toast('已更改同步范围')
  }
  let restoreDraft=null
  async function action(act,value,target) {
    const n=current()
    const task=db.todos.find(r=>r.id===value && !r.deleted)
    const f=db.folders.find(r=>r.id===value)
    switch(act) {
      case 'range': selectRange(value);return
      case 'compose':
        if(isAndroid()) return editMobile()
        $('quick').hidden=!$('quick').hidden
        if(!$('quick').hidden) $('capture').focus()
        return
      case 'fullCreate':
        if(isAndroid()) return editMobile()
        pickDate(null,true);return
      case 'postpone': {
        const ids=new Set(M.taskView(db.todos,'today').overdue)
        const moved=db.todos.filter(t=>ids.has(t.id)).map(t=>[t,t.day])
        for(const [t] of moved){t.day=today();touch(t)}
        persistSchedule()
        toast('已顺延到今天',()=>{for(const [t,day] of moved){t.day=day;touch(t)}persistSchedule()})
        return
      }
      case 'retrySave': await flush();return
      case 'cancel': dialog.close(); return
      case 'switch': menu($('switch').hidden); return
      case 'todos': case 'notes': switchMode(act); return
      case 'fullscreen': case 'minimize': case 'maximize': case 'close': await call('window',{action:act}); return
      case 'permission': await call('alarmSettings');return
      case 'alarmSettingTarget': await call('alarmSettings',{target:value});return
      case 'alarmTest':
        await call('alarmTest',{delayMs:3000})
        toast('3 秒后将试响强提醒，可锁屏或切桌面验证弹出效果')
        return
      case 'leaveSettings': leaveSettings();return
      case 'settings': settings(); return
      case 'panel': if(value==='updates') await openUpdates(true);else settings(value);return
      case 'recorder':
        if(isAndroid()) {await flush();await call('recorder')}
        else if(isWin()) ToolboxRecordings.show(dialog,modal,args=>call('export',args))
        return
      case 'updates': await openUpdates(false);return
      case 'closeUpdatePop': closeUpdatePop();return
      case 'checkUpdate': await checkUpdate();return
      case 'saveRepo': await configure({updateRepo:$('repo').value.trim()});return
      case 'defaultRepo': await configure({updateRepo:'haaharden/toolbox-desktop'});return
      case 'cancelDownload':
        if(cancellingDownload || !isUpdateDownloading()) return
        cancellingDownload=true
        syncUpdateViews()
        await call('cancelDownload')
        return
      case 'installUpdate': await installUpdate();return
      case 'launchUpdate': await startLaunchUpdate();return
      case 'openData': await call('openData');return
      case 'disconnect': ask('断开 Google Drive？','停止本机同步，保留本机内容和云端文件。','logout','断开连接');return
      case 'sync': await sync(true);return
      case 'theme': db.prefs.theme=value; theme(); change(false); settings('general'); return
      case 'type': typeset(); return
      case 'size': db.prefs.size=Number(value); theme(); change(false); typeset(); return
      case 'measure': db.prefs.measure=value; db.prefs.wide=value!=='narrow'; theme(); change(false); typeset(); return
      case 'splitRight': dialog.close(); workbench.openNoteInSplit(null,'right'); return
      case 'splitDown': dialog.close(); workbench.openNoteInSplit(null,'bottom'); return
      case 'backup': case 'restore': case 'applyBackup':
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
        change(false)
        await flush()
        toast(db.migration.warnings.length?'已导入可用内容，请在设置中核对清单':'已导入本机，旧文件已保留')
        return
      }
      case 'release':
        modal('仅本机记录','<p>允许后，开启对应栏目同步时会上传全部迁入内容，包括旧版遮挡的内容和附件。只选需要的范围。</p>'+
          choice('allow','允许所有旧待办同步','','todos')+choice('allow','允许所有旧笔记和附件同步','','notes'))
        return
      case 'allow':
        ask('允许全部本机'+(value==='todos'?'待办':'笔记和附件')+'同步？','先保存本机备份。开启该栏同步后，包括旧版遮挡内容在内的记录会上传到当前连接的 Google Drive。','allowConfirmed','允许同步',value);return
      case 'reviewNotes':
        if(activeScope('notes')) ask('允许全部本机笔记同步？','将先创建本机备份，再上传仅本机的笔记、文件夹、历史版本和附件，包括回收站及旧版遮挡内容。只想同步一篇时，请在该笔记的更多菜单中单独允许。','allowConfirmed','备份并同步','notes')
        return
      case 'includeTodos':
        if(activeScope('todos') && db.todos.some(r=>r.local)) await shareLocal('todos')
        return
      case 'allowConfirmed':
        await shareLocal(value)
        return
      case 'undo': {
        const fn=undo
        $('toast').hidden=true;undo=null
        await fn?.()
        return
      }
      case 'taskMenu': if(isAndroid()) return editMobile(task)
        if(task || !value) pickDate(task,!!task);return
      case 'quickTime':
        if(isAndroid() && task) return editMobile(task)
        if(task) ToolboxPickers.inline(target,task.time,time=>{
          if(!M.validClock(time) || task.deleted) return
          task.time=time;touch(task);persistSchedule()
          if(!M.nextAlarm(task,Date.now())) toast('所选时间已过，不会补发提醒')
        })
        return
      case 'toggle': case 'erase': {
        if(!task) return
        dialog.close()
        const prev={deleted:task.deleted,done:task.done,doneAt:task.doneAt,day:task.day}
        let copy
        if(act==='erase') task.deleted=true
        else if(!task.done && task.cycle) {
          const day=M.occurrence(task,today())
          const next=M.following(task,day)
          if(!next) throw Error('无法计算下次日期')
          copy=touch({...task,id:M.id(),clock:{},cycle:null,done:true,doneAt:Date.now(),day})
          db.todos.push(copy)
          task.day=next
        } else {task.done=!task.done;task.doneAt=task.done?Date.now():null}
        touch(task);persistSchedule()
        toast(act==='erase'?'已删除待办':copy?'本次完成，下次 '+task.day:task.done?'已完成':'已恢复待办',()=>{
          if(copy){copy.deleted=true;touch(copy)}
          Object.assign(task,prev);touch(task);persistSchedule()
        })
        return
      }
      case 'rail': toggleRail(!$('notes').classList.contains('shown')); return
      case 'dismiss': toggleRail(false);return
      case 'read': setReading(!Boolean($('desk')?.classList.contains('reading')));change(false);return
      case 'discardDraft': {
        if(!blank) return
        const prior=db.notes.find(r=>r.id===draftReturnId&&!r.deleted)
        if(prior) openNote(prior)
        else { blank=null; select(undefined,false) }
        return
      }
      case 'find': dialog.close();findInNote();return
      case 'findPrev': showMatch(-1);return
      case 'findNext': showMatch(1);return
      case 'findClose': closeFind();return
      case 'copyLink': {
        const address=$('link-address')
        address.select()
        if(!document.execCommand('copy')) {toast('请手动复制选中的链接');return}
        dialog.close();toast('已复制链接');return
      }
      case 'visit': {
        const url=$('link-address').value
        dialog.close();await call('visitNoteLink',{url});return
      }
      case 'outline': {
        workbench.toggleDock('outline')
        return
      }
      case 'chapter': {
        dialog.close()
        activeEd()?.scrollToHeading(Number(value))
        return
      }
      case 'locate':
        if(inTrash()) {toggleRail(true);$('query').value='';renderLibrary();return}
        if(n) locate(n);else toggleRail(true)
        return
      case 'all':
        if(inTrash() && !$('query').value.trim()) returnFromTrash()
        else {
          $('query').value='';shelf.setTreeMode();shelf.clear()
          if(!inTrash()) reveal(n?.folder)
          renderLibrary()
          if(n) shelf.focus(N.key(n),false)
        }
        return
      case 'trash':
        if(inTrash()) {returnFromTrash();return}
        returnId=selected
        $('query').value='';shelf.clear()
        folder=':trash'
        select(visibleNotes()[0]?.id,false)
        $('documents').scrollTop=0
        return
      case 'addHere': newNote('','',value);return
      case 'new': newNote();return
      case 'open': openNote(blank?.id===value?blank:db.notes.find(r=>r.id===value),true);return
      case 'showFolder': locate(f);return
      case 'import': importFolder=destination();$('file').click();return
      case 'folder': createFolder();return
      case 'fold': fold(value);return
      case 'saveFolder': {
        const name=$('name').value.trim(),parent=$('parent').value||null
        if(!name) { $('name').setCustomValidity('请输入文件夹名称');$('name').reportValidity();$('name').oninput=()=>$('name').setCustomValidity('');return }
        const row=newRow(db.folders)
        M.moveFolder(db,row,parent,actor)
        row.name=name
        row.local=!!db.folders.find(x=>x.id===parent)?.local
        db.folders.push(row)
        shelf.invalidate()
        if(!current()) folder=row.id
        dialog.close()
        locate(row)
        refreshTrail();change()
        return
      }
      case 'more': more();return
      case 'move': shelf.moveDialog([N.key(n)]);return
      case 'earlier': case 'later': {
        const rows=visibleNotes()
        reorder(rows,n.id,rows.indexOf(n)+(act==='earlier'?-1:1))
        dialog.close();return
      }
      case 'shareNote':
        ask('允许这篇笔记同步','这篇笔记的正文、历史和附件会随笔记同步。仅本机文件夹的名称不会上传。','shareOne','允许');return
      case 'shareOne': n.local=false;refreshTrail();dialog.close();change();toast(activeScope('notes')?'已允许同步，等待云端核对':'已允许同步，请在云同步中开启笔记');return
      case 'history':
        modal('历史版本',n.history.length?n.history.map((h,i)=>({h,i})).sort((a,b)=>b.h.updated-a.h.updated).map(({h,i})=>choice('version',date(h.updated)+'　'+(h.title||E.text(h.html).slice(0,30)),'history',i)).join(''):'<p class="quiet">还没有历史版本</p>')
        return
      case 'version': {
        const h=n.history[Number(value)]
        if(!h) return
        const htmlToLines=src=>E.markdown(src).replace(/!\[[^\]]*\]\(data:image\/[^)]+\)/g,'[图片]')
        const diff=K.renderDiffHtml(h.html,n.html,htmlToLines)
        modal(h.title||'历史版本','<p id="version-info">'+date(h.updated)+' · 恢复后会保留当前稿</p>'+
          '<div class="diff-stats"><span class="add">+'+diff.added+' 新增行</span><span class="del">−'+diff.removed+' 删除行</span></div>'+
          '<details class="version-compare" open><summary>行级可视化对比（历史稿 → 当前稿）</summary>'+diff.html+'</details>'+
          '<hr><section style="overflow-wrap:anywhere;overflow:auto">'+E.clean(h.html)+'</section><div class="actions">'+btn('history','返回')+btn('restoreVersion','恢复此版本','',value,'primary')+'</div>')
        return
      }
      case 'restoreVersion': {
        const h=n.history[Number(value)], old={title:n.title,html:n.html,updated:n.updated}
        n.title=h.title;n.html=h.html
        M.addHistory(n,old);touch(n);dialog.close();invalidateKnowledge();workbench.syncNoteAcrossPanes(n.id);renderNote();renderLibrary();change();toast('已恢复，原稿保留在历史版本中');return
      }
      case 'delete': return shelf.askRemove([N.key(n)])
      case 'undelete': return shelf.restore(N.batch(n))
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
        } else if(/^toolbox-local-blob:\/\/b-[a-f0-9]{64}$/.test(file.data)) {
          modal(file.name,'<img alt="" src="/blobs/'+file.data.slice(-66)+'">')
        } else if(/^data:image\/(png|jpeg|gif|webp);base64,/.test(file.data)) {
          modal(file.name,'<img alt="" src="'+esc(file.data)+'">')
        }
        return
      }
    }
  }
  // Only keep a second, inert page while sliding. Both pages use the same row
  // renderer. A cancelled gesture never changes the saved range or the scroll.
  let slide=null, finger=null
  const reduced=()=>matchMedia('(prefers-reduced-motion: reduce)').matches
  const range=()=>db.prefs.range==='all'?'all':'today'
  function cancelSlide() {
    finger=null
    if(!slide) return
    clearTimeout(slide.timer)
    slide.preview.remove()
    slide=null
    $('task-page').style.removeProperty('transform')
    $('ranges').style.removeProperty('--position')
    $('todos').classList.remove('sliding','settling')
  }
  function startSlide() {
    const page=$('task-page'), viewport=$('todos')
    const sign=range()==='today'?1:-1
    const next=sign===1?'all':'today'
    const preview=document.createElement('div')
    preview.className='task-page preview'
    preview.inert=true
    preview.innerHTML='<div class="overdue"></div><div class="active-list"></div>'+
      '<details class="completed"><summary></summary><div class="done-list"></div></details>'
    preview.querySelector('details').open=$('completed').open
    drawList(preview,M.taskView(db.todos,next),next==='today')
    const width=viewport.clientWidth
    preview.style.top=page.offsetTop+viewport.scrollTop+'px'
    preview.style.left=page.offsetLeft+'px'
    preview.style.width=page.offsetWidth+'px'
    preview.style.maxHeight=viewport.clientHeight+'px'
    page.after(preview)
    slide={preview,sign,next,width}
    viewport.classList.add('sliding')
    paintSlide(0)
    fitAll(preview)
  }
  function paintSlide(fraction) {
    const {preview,width,sign}=slide
    const x=sign*width
    $('task-page').style.transform='translate3d('+(-x*fraction)+'px,0,0)'
    preview.style.transform='translate3d('+(x*(1-fraction))+'px,0,0)'
    $('ranges').style.setProperty('--position',sign===1?fraction:1-fraction)
  }
  function finishSlide(next) {
    cancelSlide()
    if(!next) return
    db.prefs.range=next
    renderTasks()
    $('todos').scrollTop=0
    change(false)
  }
  function settle(commit) {
    const next=commit?slide.next:null
    if(reduced()) return finishSlide(next)
    const current=slide
    $('todos').classList.add('settling')
    paintSlide(commit?1:0)
    const end=()=>{if(slide===current) finishSlide(next)}
    current.preview.addEventListener('transitionend',end,{once:true})
    current.timer=setTimeout(end,300)
  }
  function selectRange(next) {
    cancelSlide()
    if(range()===next) return
    if(reduced()) return finishSlide(next)
    startSlide()
    settle(true)
  }
  function wirePager() {
    const area=$('todos')
    // Android WebView may synthesize a click after a swipe on a reminder.
    // A real next tap has its own touchstart and is never debounced.
    let suppressTap=false
    area.addEventListener('click',e=>{
      if(suppressTap && e.detail && e.sourceCapabilities?.firesTouchEvents!==false) {
        suppressTap=false
        e.preventDefault()
        e.stopImmediatePropagation()
      }
    },true)
    area.addEventListener('touchstart',e=>{
      suppressTap=false
      if(e.touches.length!==1) {cancelSlide();return}
      if(slide || e.target.closest('form,.task-actions,textarea:not([readonly])')) return
      const {clientX:x,clientY:y}=e.touches[0]
      finger={x,y,last:x,at:e.timeStamp,start:e.timeStamp,v:0}
    },{passive:true})
    area.addEventListener('touchmove',e=>{
      const p=finger
      if(!p || e.touches.length!==1) return
      const {clientX:x,clientY:y}=e.touches[0]
      const dx=x-p.x,dy=y-p.y
      if(!slide) {
        if(Math.max(Math.abs(dx),Math.abs(dy))<7) return
        if(Math.abs(dx)<Math.abs(dy)*1.25) {finger=null;return}
        startSlide()
      }
      if(e.cancelable) e.preventDefault()
      const dt=e.timeStamp-p.at
      if(dt>=12) {
        p.v=slide.sign*(p.last-x)/dt
        p.at=e.timeStamp
        p.last=x
      }
      const fraction=Math.min(1,-slide.sign*dx/slide.width)
      if(!reduced()) paintSlide(Math.max(-.055,fraction<0?fraction*.14:fraction))
    },{passive:false})
    area.addEventListener('touchend',e=>{
      const p=finger
      finger=null
      if(!p) return
      // A fast fling may only deliver start/end while WebView is busy.
      const end=e.changedTouches[0]
      const dx=(end?.clientX??p.last)-p.x
      if(!slide) {
        if(Math.abs(dx)<12 || Math.abs(dx)<Math.abs((end?.clientY??p.y)-p.y)*1.25) return
        startSlide()
      }
      suppressTap=true
      if(e.cancelable) e.preventDefault()
      const fraction=-slide.sign*dx/slide.width
      const elapsed=Math.max(1,e.timeStamp-p.start)
      const speed=p.at===p.start?-slide.sign*dx/elapsed:e.timeStamp-p.at<100?p.v:0
      settle(fraction>.08 && (speed>.5 || (fraction>.32 && speed>-.5)))
    },{passive:false})
    area.addEventListener('touchcancel',cancelSlide)
    window.addEventListener('blur',cancelSlide)
    window.addEventListener('resize',cancelSlide)
  }
  function wireTaskEditing() {
    $('todos').addEventListener('click',e=>{
      const row=e.target.closest('.task')
      if(!row || e.target.closest('button')) return
      const field=row.querySelector('textarea')
      if(!field.readOnly) return
      const task=db.todos.find(t=>t.id===row.dataset.key && !t.deleted)
      if(!task) return
      if(isAndroid()) {run(()=>editMobile(task));return}
      clearTimeout(clickTimer)
      if(e.detail>=2) {
        field.readOnly=false;field.focus();field.select()
        return
      }
      clickTimer=setTimeout(()=>{if(row.isConnected && !dialog.open && mode==='todos' && !inPanel()) pickDate(task,true)},220)
    })
    $('todos').addEventListener('focusout',e=>{
      const field=e.target
      if(!field.dataset.task || field.readOnly) return
      field.readOnly=true
      const row=db.todos.find(t=>t.id===field.dataset.task)
      if(!row) return
      const text=field.value.trim()
      if(text && text!==row.text) {row.text=text;touch(row);change(true,'todos');run(flush)}
      field.value=row.text
      fit(field)
    })
  }
  function wire() {
    wirePager()
    wireTaskEditing()
    updateAccess()
    window.addEventListener('toolbox-resumed',updateAccess)
    $('alarmTime').onchange=()=>{customTime=true}
    $('capture').onfocus=()=>{
      if(!customTime && !$('capture').value) {resetDraft(); dateButton()}
    }
    document.querySelectorAll('[data-icon]').forEach(el=>el.innerHTML=icon(el.dataset.icon))
    if(host.platform==='windows') {
      $('window-tools').hidden=false
      run(paintWindow)
      window.addEventListener('toolbox-window',()=>run(paintWindow))
      window.addEventListener('toolbox-update',e=>applyUpdateSnapshot(e.detail))
        }
    document.addEventListener('click',e=>{
      const b=e.target.closest('[data-act]')
      if(!e.target.closest('#brand,#switch') && !$('switch').hidden) menu(false)
      if(updatePopOpen && !launching && !e.target.closest('#update-pop,#updates')) closeUpdatePop()
      if(frozen || !b || launching || b.disabled || e.target.closest('.editor-host,[contenteditable]')) return
      run(()=>action(b.dataset.act,b.dataset.value,b))
    })
    dialog.addEventListener('close',()=>{if(!dialog.open) restoreDraft=null})
    dialog.addEventListener('cancel',e=>{
      if(launching) e.preventDefault()
    })
    dialog.addEventListener('click',e=>{
      if(e.target!==dialog || launching) return
      const r=dialog.getBoundingClientRect()
      if(e.clientX<r.left||e.clientX>r.right||e.clientY<r.top||e.clientY>r.bottom) dialog.close()
    })
    $('quick').onsubmit=e=>{
      e.preventDefault()
      const text=$('capture').value.trim()
      if(text) {
        if(!customTime && !M.validClock($('alarmTime').value)) resetDraft()
        if(draftCycle) draftDay=M.occurrence({day:draftDay,cycle:draftCycle},today())
        const time=draftDay?$('alarmTime').value||null:null
        if(time && (!M.validClock(time) || (!draftCycle && Date.parse(draftDay+'T'+time)<=Date.now()))) {
          pickDate()
          $('nextDue').textContent='提醒时间已过，请重新选择时间或清除提醒'
          return
        }
        submitTask(null,text,draftDay,time,draftCycle)
      }
      else toast('请先输入待办内容')
      $('capture').focus()
    }
    $('capture').oninput=()=>change(false)
    $('capture').onkeydown=e=>{if(e.key==='Escape'&&!e.isComposing){e.stopPropagation();$('quick').hidden=true}}
    $('completed').ontoggle=()=>{if(mode==='todos') renderTasks()}
    $('todos').addEventListener('input',e=>{
      if(!e.target.dataset.task) return
      fit(e.target)
    })
    $('file').onchange=()=>run(async()=>{
      for(const file of $('file').files) {
        const text=await file.text(), name=file.name.replace(/\.[^.]+$/,'')
        const html=/\.html?$/i.test(file.name)?E.clean(text):/\.txt$/i.test(file.name)?'<p>'+esc(text).replace(/\r?\n/g,'<br>')+'</p>':E.fromMarkdown(text)
        newNote(name,html,importFolder)
      }
      $('file').value=''
    })
    document.addEventListener('change',e=>run(async()=>{
      const key=e.target.dataset.option
      if(!key) return
      if(key==='auto') {await configure({startOnLogin:e.target.checked});return}
      if(key==='lockScreenTitle') {
        alarmDiag=await call('alarmPrefs',{lockScreenShowTitle:e.target.checked})
        if(inPanel() && section==='general') settings('general',true)
        return
      }
      if(key==='alarmOverlay') {
        alarmDiag=await call('alarmPrefs',{overlayEnabled:e.target.checked})
        if(inPanel() && section==='general') settings('general',true)
        return
      }
      if(key.startsWith('v1-')) {
        dialog.querySelector('[data-act=readCloud]').disabled=!dialog.querySelector('input:checked')
        return
      }
      if(['notes','todos'].includes(key)) {
        if(syncBusy || serviceBusy || !host.account) return
        if(db.cloud.account!==host.account) db.cloud={account:host.account}
        delete db.cloud[key+'VerifiedAt']
        db.cloud[key]=e.target.checked
        change(false);await flush()
        if(db.cloud[key]) await sync(true)
        else {
          delete syncIssues[key]
          syncError=Object.values(syncIssues).join('。')
          refreshPanel()
        }
      } else if(['serif','loose','wide','showToolbar'].includes(key)){
        db.prefs[key]=e.target.checked
        if(key==='showToolbar') workbench.setShowToolbarAll(Boolean(db.prefs.showToolbar))
        else theme()
        change(false)
      }
    }))
    document.addEventListener('keydown',e=>{
      if(e.defaultPrevented) return
      if(e.key==='Escape' && !e.isComposing && !frozen && palette.isOpen()) {
        e.preventDefault();palette.close(true);return
      }
      if(frozen || e.isComposing || palette.isOpen() || dialog.open || document.querySelector('[data-ui-popover],.te-dialog[open],.te-lightbox')) return
      if(mode==='notes' && shelf.keyboard(e)) {e.preventDefault();return}
      if(inPanel()) {
        if(e.key==='Escape') {e.preventDefault();window.toolboxBack()}
        return
      }
      if(mode==='todos' && !e.target.matches('input,textarea,[contenteditable]') && !e.altKey && !e.shiftKey && e.key.toLowerCase()==='n'){
        e.preventDefault()
        if(!$('quick').hidden) $('capture').focus()
        else run(()=>action('compose'))
        return
      }
      if(mode==='notes' && (e.ctrlKey||e.metaKey) && e.key==='\\') {
        e.preventDefault();workbench.toggleDock();return
      }
      if(mode==='notes' && e.altKey && (e.key==='ArrowLeft'||e.key==='ArrowRight')) {
        e.preventDefault();workbench.navigateHistory(null,e.key==='ArrowLeft'?-1:1);return
      }
      if(mode==='notes' && (e.ctrlKey||e.metaKey) && !e.shiftKey && e.key.toLowerCase()==='w') {
        const g=workbench.activeGroup(), t=workbench.activeTab(g)
        if(g && t && !t.pinned && (g.tabs.length>1 || WB.allGroups(db.prefs.workbench?.layout).length>1)) {
          e.preventDefault();workbench.closeTab(g.id,t.id);return
        }
      }
      if(mode==='notes' && activeEd() && !e.shiftKey && (e.ctrlKey||e.metaKey) && e.key.toLowerCase()==='f'){
        e.preventDefault()
        if(mobile.matches) toggleRail(false)
        findInNote();return
      }
      if(e.altKey && ['1','2'].includes(e.key)) {e.preventDefault(); switchMode(e.key==='1'?'todos':'notes');return}
      if(e.target.dataset.task) {
        const field=e.target, task=db.todos.find(t=>t.id===field.dataset.task)
        if(e.key==='Escape') {field.value=task.text;field.blur();return}
        if(e.key==='Enter' && !e.shiftKey) {
          e.preventDefault()
          if(field.readOnly) run(()=>action('taskMenu',task.id))
          else field.blur()
          return
        }
      }
      if(e.key==='Escape') {if(window.toolboxBack()) e.preventDefault();return}
      if((e.ctrlKey||e.metaKey) && e.key.toLowerCase()==='s'){e.preventDefault();run(flush)}
      if(mode==='notes' && (e.ctrlKey||e.metaKey) && e.key.toLowerCase()==='n'){e.preventDefault();newNote()}
    })

    window.toolboxBack=()=>{
      if(palette.close(true)) return true
      const lightbox=document.querySelector('.te-lightbox')
      if(lightbox) { lightbox.remove(); return true }
      if(document.querySelector('[data-ui-popover]')) {
        window.dispatchEvent(new KeyboardEvent('keydown',{key:'Escape'}))
        return true
      }
      const editing=document.querySelector('.te-dialog[open]')
      if(editing) editing.close()
      else if(launching) return true
      else if(updatePopOpen) closeUpdatePop()
      else if(dialog.open) dialog.close()
      else if(inPanel() && section && mobile.matches) settings('')
      else if(inPanel()) leaveSettings()
      else if(!$('switch').hidden) menu(false)
      else if(mode==='notes' && $('find-bar') && !$('find-bar').hidden) closeFind()
      else if(mode==='notes' && mobile.matches && workbench.getDockState().open) workbench.toggleDock(null,false)
      else if(mode==='notes' && shelf.back()) return true
      else if(mode==='notes' && mobile.matches && $('notes').classList.contains('shown')) toggleRail(false)
      else return false
      return true
    }
    let width=innerWidth
    window.addEventListener('resize',()=>{if(width!==innerWidth){width=innerWidth;fitAll()}})
    mobile.addEventListener('change',()=>{toggleRail(!mobile.matches);if(mode==='notes')workbench.renderLayout(false);if(inPanel()) settings(section,true)})
    systemDark.addEventListener('change',theme)
    window.addEventListener('online',()=>scheduleSync(1000))
    const savePosition=()=>{
      if(!db || frozen) return
      const p=db.prefs
      if(mode==='notes'||$('todos').scrollTop!==(p.top||0)) change(false)
      run(flush)
    }
    const refreshDay=()=>{
      if(mode==='todos' && !customTime && !$('capture').value && !dialog.open && !document.querySelector('[data-ui-popover]') &&
        Date.parse(draftDay+'T'+$('alarmTime').value)<=Date.now()) {resetDraft();dateButton()}
      if(mode==='todos' && displayedDay!==today() && !document.activeElement?.dataset.task) {
        if(!customTime && !$('capture').value) resetDraft()
        renderTasks()
      }
    }
    let externalSyncing=false
    window.toolboxExternalSync=()=>{
      if(!isAndroid() || !db || frozen || externalSyncing) return
      externalSyncing=true
      call('loadDiskTodos').then(disk=>{
        if(!disk || !Array.isArray(disk.todos)) return
        const map=new Map(db.todos.map(r=>[r.id,r]))
        let changed=false
        for(const raw of disk.todos) {
          if(!raw?.id) continue
          const mine=map.get(raw.id)
          if(!mine) {
            map.set(raw.id,{...raw,local:raw.local===true})
            changed=true
          } else {
            const merged=M.resolve('todos',mine,raw)
            if(mine.local) merged.local=true
            if(JSON.stringify(merged)!==JSON.stringify(mine)) {
              map.set(raw.id,merged)
              changed=true
            }
          }
        }
        if(changed) {
          db.todos=[...map.values()]
          delete db.cloud.todosVerifiedAt
          renderTasks()
          workbench?.refreshAllTodosViews?.()
          scheduleSync(800)
        }
      }).catch(()=>{}).finally(()=>{externalSyncing=false})
    }
    window.toolboxOpenTodo=id=>{
      if(!db || !id) return
      if(inPanel()) leaveSettings()
      if(mode!=='todos') switchMode('todos')
      const task=db.todos.find(t=>t.id===id && !t.deleted)
      if(!task) return
      const curDay=task.cycle && !task.done ? M.occurrence(task,today()) : task.day
      if(task.done) {
        const details=$('completed')
        if(details) details.open=true
      }
      if(task.done || !curDay || curDay>today()) db.prefs.range='all'
      renderTasks()
      requestAnimationFrame(()=>{
        const row=document.querySelector('.task[data-key="'+CSS.escape(id)+'"]')
        if(!row) return
        row.scrollIntoView({behavior:'smooth',block:'center'})
        row.classList.remove('task-flash')
        void row.offsetWidth
        row.classList.add('task-flash')
        setTimeout(()=>row.classList.remove('task-flash'),2400)
      })
    }
    window.addEventListener('toolbox-resumed',()=>{
      refreshDay()
      if(isAndroid()) window.toolboxExternalSync?.()
    })
    setInterval(refreshDay,60000)
    window.addEventListener('toolbox-pausing',savePosition)
    document.addEventListener('visibilitychange',()=>{if(document.hidden) savePosition(); else scheduleSync(1000)})
    window.addEventListener('focus',()=>scheduleSync(1800))
    setInterval(()=>{if(!document.hidden && !syncBusy) scheduleSync(1000)},90000)
  }
  window.addEventListener('toolbox-closing',()=>run(async()=>{
    if(directoryWrite) await directoryWrite
    if(db && mode && !frozen) {
      const p=db.prefs
      if(mode==='notes'||$('todos').scrollTop!==(p.top||0)) change(false)
      await flush()
    }
    await call('window',{action:'closed'})
  }))
  const startup=$('startup')
  $('retry').onclick=()=>location.reload()
  function stage(message) {
    $('loading').textContent=message
  }
  async function start() {
    const platform=window.NativeWorkspace?'android':'windows'
    const slowHint=setTimeout(()=>{if(!startup.hidden && !$('loading').textContent) stage('正在打开工作区…')},2200)
    const [data,winPrefs]=await Promise.all([
      call('load'),
      platform==='windows'?call('preferences').catch(()=>({})):Promise.resolve({}),
    ])
    clearTimeout(slowHint)
    host={platform,account:null}
    db=M.open(data)
    if(platform==='windows') {
      prefs=winPrefs||{}
      if(!db.prefs.theme && ['dark','light'].includes(prefs.theme)) db.prefs.theme=prefs.theme
    }
    theme()
    if(!db.migration.reviewed) {
      // Never write an empty library before the verified migration snapshot.
      frozen=true
      if(platform==='windows') call('ready').catch(()=>{})
      stage('正在备份旧版记录…')
      try { await preview(true) }
      catch(error) { db=null; throw error }
      finally { frozen=false }
    }
    wire()
    hydrate(db)
    const saved=db.prefs.editDraft
    if(isAndroid() && saved?.value?.text){
      const row=db.todos.find(t=>t.id===saved.id && !t.deleted)
      if(!saved.id || (row && row.updated===saved.updated)) run(()=>editMobile(row,saved.value))
      else {delete db.prefs.editDraft;change(false);run(()=>editMobile(null,saved.value))}
    }
    startup.hidden=true
    status()
    if(isWin()) setTimeout(()=>{if(!update.checkedAt) checkUpdate()},4000)
    if(data?.migration?.reviewed && db.todos.some((t,i)=>JSON.stringify(t.cycle)!==JSON.stringify(data.todos[i]?.cycle) || t.time!==data.todos[i]?.time || t.day!==data.todos[i]?.day || t.strongAlert!==data.todos[i]?.strongAlert)) {
      change(false)
      run(flush)
    }
    requestAnimationFrame(()=>{
      call('ready',{height:innerHeight,content:$(mode).clientHeight}).catch(()=>{})
    })
    // Resolve account credentials asynchronously after first paint (avoids blocking boot on DPAPI).
    call('status').then(statusInfo=>{
      if(!statusInfo) return
      host={platform,...statusInfo}
      if(inPanel()) refreshPanel()
      scheduleSync(1500)
    }).catch(()=>{})
  }
  start().catch(e=>{
    frozen=true
    $('todos').hidden=true
    $('notes').hidden=true
    startup.hidden=false
    stage(e?.message || '工作区未能载入，原有记录仍在本机')
    $('retry').hidden=false
    call('startupError').catch(()=>{})
  })
})()
