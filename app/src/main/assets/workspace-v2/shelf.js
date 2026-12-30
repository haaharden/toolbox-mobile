// Notebook rail: pointer, keyboard and touch share the same explicit targets.
// No command infers a target from the editor selection or a translated title.
globalThis.ToolboxShelf=function(ctx) {
  'use strict'
  const {$,state,current,draft,inTrash,icon,esc,label,plain,modal,btn,toast,run,change,mobile}=ctx
  const N=globalThis.ToolboxNotebook, tree=$('documents'), menu=$('shelf-menu'), shade=$('shelf-shade')
  const dialog=$('dialog'), query=$('query'), grip=$('rail-grip')
  const prefs=()=>state().prefs
  const marked=new Set(), expanded=new Set()
  let idx, multi=false, anchor, menuKeys=[], opener, editKey, pending, drag, press, suppress=0
  let railMode='tree', activeTag=''
  const index=()=>idx??=N.index(state())
  const invalidate=()=>{idx=null}
  const stars=()=>Array.isArray(prefs().favorites)?prefs().favorites:[]
  const name=r=>'parent' in r?r.name:label(r)
  const title=k=>name(index().all.get(k))
  const node=k=>tree.querySelector('[data-key="'+k+'"]')
  const keys=()=>Array.from(tree.querySelectorAll('[data-key]'),el=>el.dataset.key)
  const tool=(cmd,i,text,cls='')=>'<button type="button" class="'+cls+'" data-lib="'+cmd+'" title="'+esc(text)+'" aria-label="'+esc(text)+'">'+(i?icon(i,16):esc(text))+'</button>'
  const selected=()=>[...marked]
  function clear(){marked.clear();multi=false;anchor=null}
  function focus(k,keyboard=true) {
    const el=node(k)
    el?.scrollIntoView({block:'nearest'})
    if(keyboard) el?.querySelector('.doc,.nav')?.focus({preventScroll:true})
  }
  const isDir=k=>k.startsWith('f:')
  const hit=(s,q)=>{
    const i=q?s.toLowerCase().indexOf(q):-1
    return i<0?esc(s):esc(s.slice(0,i))+'<mark>'+esc(s.slice(i,i+q.length))+'</mark>'+esc(s.slice(i+q.length))
  }
  function render() {
    if(editKey) return
    const lib=index(), folded=new Set(prefs().folded), q=query.value.trim().toLowerCase(), bin=inTrash()
    const active=current(), temp=draft(), favorites=new Set(stars()), scroll=tree.scrollTop
    const out=[]
    const item=(r,detail=false)=>{
      const k=N.key(r), dir=isDir(k), open=!folded.has(r.id), title=name(r)
      const route=lib.path(N.parent(r)) || (dir?'顶层':'未归档')
      const markedHere=marked.has(k), favorite=favorites.has(k)
      const chosen=dir?active?.folder===r.id:active===r
      let sub=detail?'<small>'+hit(route,q)+'</small>':''
      if(q&&!dir) {
        const s=plain(r), pos=s.toLowerCase().indexOf(q)
        if(pos>=0) sub+='<small>'+hit((pos>8?'…':'')+s.slice(Math.max(0,pos-8),pos+q.length+32),q)+'</small>'
      }
      const text='<span><b>'+hit(title,q)+'</b>'+sub+'</span>'
      const start='<div class="shelf-row '+(dir?'folder-row':'note-row')+(markedHere?' marked':'')+(chosen?' chosen':'')+
        (detail?' detailed':'')+'" '+(temp===r?'':'data-key="'+k+'" draggable="'+(!multi&&!mobile.matches)+'"')+'>'
      const check=multi && r!==temp?tool('mark',markedHere?'checked':'square',markedHere?'取消选择':'选择','mark-item'):''
      const side=r===temp?btn('discardDraft','关闭空白草稿','close','','discard-blank'):multi?'':tool('menu','more',title+' 的操作','row-tools')
      const pin=favorite?'<i class="favorite">'+icon('pin',13)+'</i>':''
      if(dir) {
        const count=lib.counts.get(r.id)
        return start+check+'<button class="nav" data-act="'+(detail?'showFolder':'fold')+'" data-value="'+r.id+
          '" title="'+esc(title)+'" aria-expanded="'+open+'">'+(detail?'':icon(open?'down':'next',14))+icon(open?'folderOpen':'folder',17)+
          text+pin+(count?'<small>'+count+'</small>':'')+'</button>'+
          (multi?'':btn('addHere','在此新建笔记','plus',r.id,'add-here')+side)+'</div>'
      }
      return start+check+'<button class="doc '+(chosen?'current':'')+'" data-act="open" data-value="'+r.id+
        '" title="'+esc(title)+'"'+(chosen?' aria-current="page"':'')+'>'+icon('file',16)+text+pin+'</button>'+side+'</div>'
    }
    let count=0
    if(bin) {
      const batches=[...lib.groups.entries()].map(([token,rows])=>{
        const dirs=new Set(rows.filter(r=>'parent'in r).map(r=>r.id))
        const roots=rows.filter(r=>!dirs.has(N.parent(r)))
        const time=rows.reduce((t,r)=>Math.max(t,r.updated),0)
        return {token,rows,dirs,roots,time}
      }).sort((a,b)=>b.time-a.time)
      for(const {token,rows,dirs,roots,time} of batches) {
        const matches=q?rows.filter(r=>match(r,q)) : rows
        if(!matches.length) continue
        count++
        const first=roots[0]||rows[0], docs=rows.length-dirs.size
        const heading=roots.length>1?name(first)+' 等 '+roots.length+' 项':name(first)
        const info=(dirs.size?dirs.size+' 个文件夹 · ':'')+docs+' 篇笔记'
        const origin=lib.path(N.parent(first))||('parent' in first?'顶层':'未归档')
        const open=q || expanded.has(token)
        out.push('<section class="recycle" data-token="'+token+'"><div class="row"><button class="group-name" data-lib="details" aria-expanded="'+!!open+'">'+
          icon(dirs.size?'folder':'file',16)+'<span><b>'+hit(heading,q)+'</b><small>'+esc(info)+' · '+esc(ctx.date(time))+'</small><small>'+esc(origin)+'</small></span></button>'+
          tool('restore','rotate','恢复'+(rows.length>1?'整组':'')+'「'+heading+'」')+'</div>')
        if(open) {
          for(const r of matches) out.push('parent' in r?'<div class="bin-dir">'+icon('folder',14)+hit(lib.path(r.id),q)+'</div>':
            '<button class="doc '+(r===active?'current':'')+'" data-act="open" data-value="'+r.id+'">'+icon('file',15)+
            '<span><b>'+hit(name(r),q)+'</b><small>'+hit(lib.path(r.folder)||'未归档',q)+'</small></span></button>')
        }
        out.push('</section>')
      }
    } else if(railMode==='tags' && !q) {
      const kIdx=ctx.knowledge?.()
      const tagList=kIdx?.sortedTags||[]
      if(activeTag) {
        const list=(kIdx?.tags.get(activeTag)||[]).slice().sort((a,b)=>b.updated-a.updated)
        count=list.length
        out.push('<button type="button" class="tag-chip-row active" data-lib="clearTag"><span>← #' + esc(activeTag) + '</span><small>' + list.length + ' 篇</small></button>')
        for(const r of list) out.push(item(r,true))
      } else {
        count=tagList.length
        for(const [tag,notes] of tagList) {
          out.push('<button type="button" class="tag-chip-row" data-lib="pickTag" data-tag="' + esc(tag) + '"><span>#' + esc(tag) + '</span><small>' + notes.length + '</small></button>')
        }
      }
    } else if(q) {
      const rows=lib.folders.concat(lib.documents).filter(r=>match(r,q)).sort((a,b)=>
        Number(name(b).toLowerCase().includes(q))-Number(name(a).toLowerCase().includes(q))||b.updated-a.updated)
      count=rows.length
      for(const r of rows) out.push(item(r,true))
    } else {
      if(favorites.size) {
        const pinned=[...favorites].map(k=>lib.all.get(k)).filter(r=>r&&!r.deleted)
        if(pinned.length) out.push('<div class="pins">'+pinned.map(r=>'<button data-lib="favorite" data-ref="'+N.key(r)+'" title="'+esc(name(r))+'">'+icon('pin',14)+'<span>'+esc(name(r))+'</span></button>').join('')+'</div>')
      }
      const pushNotes=id=>{
        for(const r of lib.notes.get(id)||[]) out.push(item(r))
        if(temp && lib.base(temp)===id) out.push(item(temp))
      }
      const stack=[...(lib.dirs.get(null)||[])].reverse()
      while(stack.length) {
        const f=stack.pop()
        if(typeof f==='string') {pushNotes(f);out.push('</div>');continue}
        out.push(item(f))
        if(folded.has(f.id)) continue
        out.push('<div class="branch">')
        const children=lib.dirs.get(f.id)||[]
        if(!children.length&&!lib.notes.has(f.id)&&temp?.folder!==f.id&&!multi)
          out.push(ctx.choice('addHere','写第一篇笔记','plus',f.id,'write-first'))
        stack.push(f.id)
        for(let i=children.length-1;i>=0;i--) stack.push(children[i])
      }
      if(lib.notes.has(null)||temp&&!lib.base(temp)) out.push('<div class="roots">未归档</div>')
      pushNotes(null)
    }
    query.placeholder=bin?'搜索回收站':'搜索全部笔记'
    query.setAttribute('aria-label',query.placeholder)
    $('searchbox').classList.toggle('filled',!!q)
    const railTabs=$('rail-tabs')
    if(railTabs) {
      railTabs.hidden=bin
      railTabs.querySelector('[data-lib=railTree]')?.setAttribute('aria-pressed',String(railMode==='tree'))
      railTabs.querySelector('[data-lib=railTags]')?.setAttribute('aria-pressed',String(railMode==='tags'))
    }
    $('libraryTitle').textContent=q?(bin?'回收站搜索':'搜索结果')+' · '+count:bin?'回收站':railMode==='tags'?(activeTag?'#'+activeTag+' · '+count:'标签 · '+count):'文件夹'
    $('returnTree').textContent=q && bin?'清除搜索':'返回目录'
    $('returnTree').hidden=!q&&!bin&&railMode==='tree'
    $('trash').classList.toggle('current',bin)
    $('multiple').hidden=bin||multi||railMode==='tags'
    $('rail').querySelector('[data-act=folder]').hidden=bin||railMode==='tags'
    $('rail').querySelector('[data-act=new]').title='新建笔记 · '+(bin?'未归档':lib.path(ctx.destination())||'未归档')+' (Ctrl+N)'
    const bar=$('batch-bar')
    bar.hidden=!multi
    if(multi) bar.innerHTML='<span class="fill">已选 '+marked.size+' 项</span>'+tool('move','folder','移动所选')+tool('remove','trash','移至回收站','danger')+tool('done','','完成')
    tree.innerHTML=out.join('')||'<div class="quiet">'+(q?'没有匹配的内容':bin?'回收站为空':railMode==='tags'?'暂无标签，在正文中输入 #标签 即可归类':'还没有笔记')+'</div>'
    tree.scrollTop=scroll
  }
  function match(r,q) {
    return name(r).toLowerCase().includes(q) || index().path(N.parent(r)).toLowerCase().includes(q) ||
      !('parent' in r) && plain(r).toLowerCase().includes(q)
  }
  function update(r) {
    if(editKey||inTrash()) return
    if(query.value.trim()) {render();return}
    const k=N.key(r), title=name(r)
    const el=node(k)?.querySelector('.doc')
    if(el) {
      el.title=title
      el.querySelector('b').textContent=title
      const more=node(k).querySelector('.row-tools')
      if(more){more.title=title+' 的操作';more.setAttribute('aria-label',more.title)}
    }
    const pin=tree.querySelector('[data-ref="'+k+'"]')
    if(pin){pin.title=title;pin.querySelector('span').textContent=title}
  }
  function toggle(k,range=false) {
    multi=true
    if(k) {
      const rows=keys(), a=rows.indexOf(anchor), b=rows.indexOf(k)
      if(range&&a>=0) for(const x of rows.slice(Math.min(a,b),Math.max(a,b)+1)) marked.add(x)
      else {
        if(marked.has(k)) marked.delete(k); else marked.add(k)
        anchor=k
      }
    }
    render()
    if(k) focus(k)
  }
  function hide(returnFocus=false) {
    if(menu.hidden) return false
    menu.hidden=true;shade.hidden=true
    tree.querySelector('.aim')?.classList.remove('aim')
    if(returnFocus) opener?.focus({preventScroll:true})
    opener=null
    return true
  }
  function show(k,source,x,y) {
    if(ctx.busy()||editKey||!k||inTrash()) return
    hide()
    if(multi&&!marked.has(k)) {clear();render()}
    menuKeys=multi?selected():[k]
    const many=menuKeys.length>1, dir=isDir(k), el=node(k)
    opener=source?.isConnected?source:el?.querySelector('.nav,.doc')
    const item=(cmd,i,text,hot='')=>'<button role="menuitem" data-lib="'+cmd+'" class="'+(cmd==='remove'?'danger':'')+'">'+icon(i,16)+'<span>'+esc(text)+'</span><kbd>'+hot+'</kbd></button>'
    menu.innerHTML='<div class="menu-label">'+esc(many?'已选 '+menuKeys.length+' 项':title(k))+'</div>'+
      (!many&&dir?item('write','write','在此新建笔记')+item('child','folderPlus','新建子文件夹')+item('import','import','导入到此处')+'<hr>':'')+
      (!many?item('rename','type','重命名','F2')+item('pin','pin',stars().includes(k)?'取消收藏':'收藏'):'')+
      item('move','folder','移动到…')+(!many&&query.value?item('locate','panel','在目录中定位'):'')+
      (!multi?item('multi','checked','选择多项'):'')+'<hr>'+item('remove','trash','移至回收站','Del')
    el?.classList.add('aim')
    const rect=opener?.getBoundingClientRect()
    menu.hidden=false;shade.hidden=false
    menu.style.left=Math.max(8,Math.min(x??rect.right,innerWidth-menu.offsetWidth-8))+'px'
    menu.style.top=Math.max(8,Math.min(y??rect.bottom,innerHeight-menu.offsetHeight-8))+'px'
    menu.querySelector('button').focus({preventScroll:true})
  }
  function rename(k) {
    clear();render()
    const el=node(k), r=index().all.get(k)
    if(!el||!r||r.deleted) return
    const field=document.createElement('input')
    field.className='inline-name'
    field.setAttribute('aria-label','重命名')
    field.value=isDir(k)?r.name:r.title
    field.placeholder=name(r)
    if(isDir(k)) field.maxLength=160
    editKey=k
    el.draggable=false
    el.replaceChildren(field)
    function end(ok) {
      if(editKey!==k) return
      editKey=null
      const value=field.value.trim()
      if(ok && value && value!==(isDir(k)?r.name:r.title)) ctx.rename(r,value)
      invalidate();render()
      if(ok) focus(k)
    }
    field.onkeydown=e=>{
      e.stopPropagation()
      if(!e.isComposing && (e.key==='Enter'||e.key==='Escape')) {e.preventDefault();end(e.key==='Enter')}
    }
    field.onblur=()=>end(true)
    field.focus();field.select()
  }
  const desc=rows=>rows.length===1?'「'+name(rows[0])+'」':rows.length+' 项'
  function askRemove(list) {
    const {rows,top,dirs,notes}=N.collect(index(),list)
    const plan={list,signature:N.fingerprint(rows)}
    if(rows.length===1) return remove(plan)
    const nested=top.length===1?dirs-1:dirs
    const info=[nested?nested+(top.length===1?' 个子文件夹':' 个文件夹'):'',notes?notes+' 篇笔记':''].filter(Boolean).join('、')
    modal('将'+desc(top)+'移至回收站？','<p class="recycle-info">'+icon('folder',17)+esc(info)+'</p><p>可从回收站整组恢复，保留层级、历史和附件。已单独删除的内容不受影响。</p>'+
      '<div class="actions">'+btn('cancel','取消')+tool('confirm','','移至回收站','confirm-trash')+'</div>')
    pending=plan
    dialog.querySelector('[data-act=cancel]').focus()
  }
  async function remove({list,signature}) {
    const lib=N.index(state()), {token,edits}=N.trash(lib,list,signature)
    const removed=new Set(edits.map(([r])=>r))
    const prev=current(), replacing=removed.has(prev)
    let next
    if(replacing) {
      const peers=lib.notes.get(lib.base(prev)), i=peers.indexOf(prev)
      next=peers.slice(i+1).concat(peers.slice(0,i).reverse()).find(r=>!removed.has(r))
    }
    dialog.close()
    await ctx.commit(edits)
    clear();invalidate()
    ctx.afterRemove(replacing,next,prev)
    toast('已移至回收站 · '+edits.length+' 项',()=>restore(token,replacing&&current()===next?prev:null))
  }
  async function restore(token,preferred=null) {
    const {edits,missing}=N.restore(index(),token), rows=edits.map(([r])=>r)
    const opened=inTrash()?(rows.includes(current())?current():rows.find(r=>!('parent' in r))):preferred
    await ctx.commit(edits)
    invalidate();expanded.delete(token)
    const members=new Set(rows)
    const top=rows.find(r=>!members.has(index().all.get('f:'+N.parent(r))))||rows[0]
    ctx.afterRestore(top,opened)
    toast(missing?'原目录已删除，已恢复到顶层或未归档':'已恢复'+(rows.length>1?'整组 · '+rows.length+' 项':desc(rows)),()=>ctx.locate(top),'定位')
  }
  function moveDialog(list) {
    const lib=index(), {rows,top}=N.collect(lib,list)
    const excluded=new Set(rows)
    const places=[null,...lib.folders.filter(f=>!excluded.has(f))]
    const recent=Array.isArray(prefs().recentPlaces)?prefs().recentPlaces:[]
    const rank=f=>{const n=recent.indexOf(f?.id??null);return n<0?Infinity:n}
    places.sort((a,b)=>rank(a)-rank(b))
    modal('移动'+desc(top)+'到','<input type="search" id="place-search" aria-label="搜索文件夹" placeholder="搜索文件夹">'+
      '<div id="places"></div><div class="actions">'+btn('cancel','取消')+'</div>')
    pending={list}
    const input=$('place-search')
    input.oninput=()=>{
      const q=input.value.trim().toLowerCase()
      $('places').innerHTML=places.map(f=>{
        const dest=f?.id??null, text=dest?lib.path(dest):'顶层 / 未归档'
        if(!text.toLowerCase().includes(q)) return ''
        const here=top.every(row=>N.parent(row)===dest)
        return '<button data-lib="place" data-place="'+(dest||'')+'" '+(here?'disabled':'')+'>'+icon('folder',16)+
          '<span>'+esc(text)+'</span><small>'+(here?'当前':rank(f)<Infinity?'最近':'')+'</small></button>'
      }).join('')||'<p class="quiet">没有匹配的文件夹</p>'
    }
    input.oninput();input.focus()
  }
  async function move(list,dest,before,append=false) {
    const edits=N.move(index(),list,dest,before,append)
    dialog.close()
    if(!edits.length) {toast('位置没有变化');return}
    const old=edits.map(([r])=>[r,{['parent' in r?'parent':'folder']:N.parent(r),order:r.order}])
    await ctx.commit(edits)
    const recent=Array.isArray(prefs().recentPlaces)?prefs().recentPlaces:[]
    prefs().recentPlaces=[dest,...recent.filter(id=>id!==dest)].slice(0,5)
    invalidate();clear();ctx.afterMove(dest)
    toast('已移动到'+(index().path(dest)||'顶层'),async()=>{
      await ctx.commit(old)
      invalidate();ctx.afterMove(N.parent(index().all.get(list[0])))
      toast('已撤销移动')
    })
  }
  function act(b) {
    const cmd=b.dataset.lib, inMenu=menu.contains(b)
    const list=inMenu?menuKeys:selected(), k=list[0]
    hide()
    if(cmd==='railTree') {railMode='tree';activeTag='';render();return}
    if(cmd==='railTags') {clear();railMode='tags';activeTag='';render();return}
    if(cmd==='pickTag') {railMode='tags';activeTag=b.dataset.tag||'';render();return}
    if(cmd==='clearTag') {activeTag='';render();return}
    if(cmd==='mark') return toggle(b.closest('[data-key]').dataset.key)
    if(cmd==='menu') return show(b.closest('[data-key]').dataset.key,b)
    if(cmd==='done') {clear();render();return}
    if(cmd==='multi') return toggle(inMenu?k:null)
    if(cmd==='confirm') return remove(pending)
    if(cmd==='place') return move(pending.list,b.dataset.place||null)
    if(cmd==='restore'||cmd==='details') {
      const token=b.closest('[data-token]').dataset.token
      if(cmd==='restore') return restore(token)
      if(expanded.has(token)) expanded.delete(token); else expanded.add(token)
      render();return
    }
    if(cmd==='favorite') {
      const r=index().all.get(b.dataset.ref)
      clear()
      if('parent' in r) ctx.locate(r);else ctx.open(r)
      return
    }
    if(!k) {toast('请先选择要整理的项目');return}
    if(cmd==='move') return moveDialog(list)
    if(cmd==='remove') return askRemove(list)
    if(cmd==='rename') return rename(k)
    if(cmd==='pin') {
      const pins=new Set(stars())
      if(pins.has(k)) pins.delete(k);else pins.add(k)
      prefs().favorites=[...pins];change(false);render();return
    }
    const r=index().all.get(k)
    clear()
    if(cmd==='locate') ctx.locate(r)
    if(cmd==='write') ctx.newNote(r.id)
    if(cmd==='child') ctx.newFolder(r.id)
    if(cmd==='import') ctx.importTo(r.id)
  }
  function back() {
    if(hide(true)) return true
    if(editKey) {
      tree.querySelector('input')?.dispatchEvent(new KeyboardEvent('keydown',{key:'Escape'}))
      return true
    }
    if(multi) {clear();render();return true}
    if(query.value) {query.value='';render();return true}
    if(inTrash()) {ctx.returnFromTrash();return true}
    return false
  }
  function keyboard(e) {
    if(e.isComposing||ctx.busy()) return false
    const key=e.key, mod=e.ctrlKey||e.metaKey
    if(!menu.hidden) {
      if(key==='Escape') hide(true)
      else if(['Tab','ArrowUp','ArrowDown','Home','End'].includes(key)) {
        const actions=[...menu.querySelectorAll('button')]
        const i=actions.indexOf(document.activeElement)
        actions[key==='Home'?0:key==='End'?actions.length-1:(i+(key==='ArrowUp'||e.shiftKey?-1:1)+actions.length)%actions.length].focus()
      } else if(key==='Enter'||key===' ') return false
      return true
    }
    if(mod&&e.shiftKey&&key.toLowerCase()==='f') {ctx.rail(true);railMode='tree';render();query.focus();query.select();return true}
    if(mod&&!e.shiftKey&&(key.toLowerCase()==='p'||key.toLowerCase()==='o')) {ctx.openPalette?.('');return true}
    if(mod&&e.shiftKey&&key.toLowerCase()==='p') {ctx.openPalette?.('> ');return true}
    if(e.target===query && (key==='ArrowDown'||key==='Enter')) {
      const first=tree.querySelector('.doc,.nav,.group-name')
      if(key==='Enter') first?.click();else first?.focus()
      return true
    }
    if(e.target.closest('input,textarea,[contenteditable],select')) return false
    const el=e.target.closest('[data-key]'), k=el?.dataset.key
    if(!k) return false
    if(key==='ContextMenu'||key==='F10'&&e.shiftKey) {show(k,e.target);return true}
    if(key==='Delete') {run(()=>askRemove(multi?selected():[k]));return true}
    if(key==='F2'&&!multi) {rename(k);return true}
    if(key===' '&&multi) {toggle(k);return true}
    if(mod&&key.toLowerCase()==='a') {multi=true;for(const id of keys()) marked.add(id);render();focus(k);return true}
    if(key==='ArrowUp'||key==='ArrowDown') {
      const rows=keys(), to=rows[rows.indexOf(k)+(key==='ArrowDown'?1:-1)]
      if(to&&e.shiftKey) {anchor??=k;toggle(to,true)}
      else if(to) focus(to)
      return true
    }
    if(key==='ArrowLeft'||key==='ArrowRight') {
      const f=index().all.get(k)
      if(isDir(k)&&!query.value&&prefs().folded.includes(f.id)===(key==='ArrowRight')) ctx.fold(f.id)
      else if(key==='ArrowLeft'&&index().base(f)) focus('f:'+index().base(f))
      return true
    }
    return false
  }
  document.addEventListener('click',e=>{
    const b=e.target.closest('[data-lib]')
    if(b&&!b.disabled&&!ctx.busy()) run(()=>act(b))
  })
  tree.addEventListener('click',e=>{
    if(Date.now()<suppress) {e.preventDefault();e.stopPropagation();return}
    const el=e.target.closest('[data-key]')
    if(el&&e.target.closest('.nav,.doc')&&(multi||e.ctrlKey||e.metaKey||e.shiftKey)) {
      e.stopPropagation();toggle(el.dataset.key,e.shiftKey)
    }
  },true)
  tree.oncontextmenu=e=>{
    const el=e.target.closest('[data-key]')
    if(!el||editKey) return
    e.preventDefault();endPress()
    show(el.dataset.key,el.querySelector('.nav,.doc'),e.clientX,e.clientY)
  }
  function endPress(){clearTimeout(press?.timer);press=null}
  tree.addEventListener('pointerdown',e=>{
    endPress()
    const el=e.target.closest('[data-key]')
    if(e.pointerType!=='touch'||!el||multi||editKey||!e.target.closest('.doc,.nav'))return
    press={x:e.clientX,y:e.clientY,timer:setTimeout(()=>{
      suppress=Date.now()+650
      show(el.dataset.key,el.querySelector('.nav,.doc'),e.clientX,e.clientY)
    },500)}
  })
  tree.addEventListener('pointermove',e=>{if(press&&Math.hypot(e.clientX-press.x,e.clientY-press.y)>9)endPress()})
  for(const event of ['pointerup','pointercancel','scroll']) tree.addEventListener(event,endPress)
  document.addEventListener('pointerdown',e=>{if(!menu.hidden&&!menu.contains(e.target)) hide()},true)
  window.addEventListener('resize',()=>hide())
  tree.addEventListener('scroll',()=>hide())
  query.oninput=()=>{clear();hide();render();tree.scrollTop=0}
  function clearDrop(){
    tree.querySelector('.drop-in,.drop-before,.drop-after')?.classList.remove('drop-in','drop-before','drop-after')
    tree.classList.remove('drop-root')
  }
  tree.ondragstart=e=>{
    const row=e.target.closest('[data-key]')
    if(!row||editKey||multi||ctx.busy()||inTrash()) {e.preventDefault();return}
    drag=row.dataset.key
    e.dataTransfer.setData('application/x-toolbox-row',drag)
    e.dataTransfer.effectAllowed='move'
  }
  function destination(e) {
    if(!drag||ctx.busy()||inTrash())return
    const el=e.target.closest('[data-key]')
    if(!el) {
      if(!query.value&&(e.target===tree||e.target.closest('.roots'))) return {dest:null,el:tree,style:'drop-root'}
      return
    }
    const k=el.dataset.key
    if(k===drag) return
    const lib=index(), target=lib.all.get(k), rect=el.getBoundingClientRect()
    const pos=(e.clientY-rect.top)/rect.height
    if(isDir(k)&&(!isDir(drag)||query.value||pos>.23&&pos<.77)) {
      return {dest:target.id,el,style:'drop-in'}
    }
    if(query.value||isDir(drag)!==isDir(k))return
    const dest=lib.base(target), peers=(isDir(k)?lib.dirs:lib.notes).get(dest)
    const after=pos>=.5, before=peers[peers.indexOf(target)+Number(after)]||null
    if(before===lib.all.get(drag)) return
    return {dest,el,style:after?'drop-after':'drop-before',before}
  }
  tree.ondragover=e=>{
    const d=destination(e)
    clearDrop()
    if(d){e.preventDefault();d.el.classList.add(d.style)}
  }
  tree.ondragleave=e=>{if(!tree.contains(e.relatedTarget))clearDrop()}
  tree.ondragend=()=>{clearDrop();drag=null}
  tree.ondrop=e=>{
    e.preventDefault()
    const d=destination(e), k=drag
    clearDrop();drag=null
    if(d) run(()=>move([k],d.dest,d.before,d.style==='drop-after'))
  }
  function resize(width) {
    const w=Math.min(480,Math.max(230,width),Math.max(230,innerWidth-400))
    $('notes').style.setProperty('--rail',w+'px')
    grip.setAttribute('aria-valuenow',w)
    prefs().railWidth=w
    ctx.fit()
  }
  grip.onpointerdown=e=>{
    if(e.button!==0)return
    e.preventDefault();grip.setPointerCapture(e.pointerId)
    grip.onpointermove=e=>resize(e.clientX)
    grip.onlostpointercapture=()=>{grip.onpointermove=null;change(false)}
  }
  grip.ondblclick=()=>{resize(Math.min(312,Math.max(256,innerWidth*.24)));change(false)}
  grip.onkeydown=e=>{
    if(['ArrowLeft','ArrowRight'].includes(e.key)){
      e.preventDefault();resize($('rail').offsetWidth+(e.key==='ArrowLeft'?-16:16));change(false)
    }
  }
  function reset(){
    clear();hide();invalidate();expanded.clear();editKey=null;pending=null;railMode='tree';activeTag=''
    $('notes').style.removeProperty('--rail')
    if(Number.isFinite(prefs().railWidth)&&!mobile.matches)resize(prefs().railWidth)
  }
  function showTag(tag) {
    clear();query.value='';railMode='tags';activeTag=tag||'';ctx.rail(true);render()
  }
  return {reset,index,invalidate,clear,render,focus,hide,keyboard,back,update,askRemove,restore,moveDialog,showTag,
    setTreeMode:()=>{railMode='tree';activeTag=''},
    busy:()=>!!editKey||!menu.hidden||!!drag||multi}
}
