// Read only user-picked archives. A full workday is never unpacked into RAM or the workspace.
;(() => {
  'use strict'
  const text = new TextDecoder('utf-8',{fatal:true})
  const utf8 = new TextEncoder()
  const idPattern = /^\d{8}_\d{6}_\d{3}[+-]\d{4}_[a-f0-9]{16}$/
  const assert = ok => { if(!ok) throw Error('归档格式或完整性校验未通过') }
  const binary = str => Uint8Array.from(atob(str),c=>c.charCodeAt(0))
  const hex = bytes => Array.from(new Uint8Array(bytes),b=>b.toString(16).padStart(2,'0')).join('')
  const hash = async bytes => hex(await crypto.subtle.digest('SHA-256',bytes))
  const time = ms => new Date(ms).toLocaleTimeString('zh-CN',{hour12:false})
  // Android signs DER ECDSA, WebCrypto takes the two fixed-width unsigned integers.
  function signature(raw) {
    const out=new Uint8Array(64)
    assert(raw[0]===48 && raw[1]===raw.length-2)
    let at=2
    for(let pos=0;pos<64;pos+=32) {
      assert(raw[at++]===2)
      const n=raw[at++]
      assert(n>0 && n<=33 && raw[at]<128 && (n===1 || raw[at]!==0 || raw[at+1]>=128))
      const start=at+(n===33?1:0)
      assert(n!==33 || !raw[at])
      out.set(raw.slice(start,at+n),pos+32-Math.min(n,32))
      at+=n
    }
    assert(at===raw.length)
    return out
  }
  async function directory(file) {
    const read=async (from,n)=>{
      assert(from>=0 && from+n<=file.size)
      return new DataView(await file.slice(from,from+n).arrayBuffer())
    }
    const end=await read(file.size-22,22)
    assert(end.getUint32(0,true)===0x06054b50)
    const size=end.getUint32(12,true), count=end.getUint16(10,true)
    assert(size<4_000_000 && count<=5000)
    const table=await read(end.getUint32(16,true),size)
    const files=new Map()
    let at=0
    for(let i=0;i<count;i++) {
      const u16=p=>table.getUint16(at+p,true), u32=p=>table.getUint32(at+p,true)
      assert(u32(0)===0x02014b50)
      const name=text.decode(new Uint8Array(table.buffer,at+46,u16(28)))
      assert(!files.has(name))
      files.set(name,{method:u16(10),offset:u32(42),length:u32(20),size:u32(24)})
      at+=46+u16(28)+u16(30)+u16(32)
    }
    return async (name,max)=>{
      const e=files.get(name)
      assert(e && e.size<=max && e.length<=max+65536 && [0,8].includes(e.method))
      const header=await read(e.offset,30)
      assert(header.getUint32(0,true)===0x04034b50)
      const from=e.offset+30+header.getUint16(26,true)+header.getUint16(28,true)
      const part=file.slice(from,from+e.length)
      const stream=e.method===0?part.stream():part.stream().pipeThrough(new DecompressionStream('deflate-raw'))
      const reader=stream.getReader(), bytes=new Uint8Array(e.size)
      let p=0
      try {
        while(true) {
          const {done,value}=await reader.read()
          if(done) break
          assert(p+value.length<=e.size); bytes.set(value,p);p+=value.length
        }
      } finally { await reader.cancel() }
      assert(p===e.size)
      return bytes
    }
  }
  async function archive(file) {
    const extract=await directory(file)
    const list=JSON.parse(text.decode(await extract('index.json',2_000_000)))
    assert(Array.isArray(list) && list.length>0 && list.length<2500)
    return list.map(row=>{
      const {day,id,durationMs,startMs}=row
      assert(idPattern.test(id) && /^\d{4}-\d\d-\d\d$/.test(day) && Number.isSafeInteger(startMs) && durationMs>0 && durationMs<=600000)
      const base=day+'/'+id
      const load=async ()=>{
        const signed=JSON.parse(text.decode(await extract(base+'.meta.json',65536)))
        const keyBytes=binary(signed.publicKey)
        const key=await crypto.subtle.importKey('spki',keyBytes,{name:'ECDSA',namedCurve:'P-256'},false,['verify'])
        assert(await crypto.subtle.verify({name:'ECDSA',hash:'SHA-256'},key,signature(binary(signed.signature)),utf8.encode(signed.payload)))
        const p=JSON.parse(signed.payload)
        assert(p.start.id===id && p.start.startMs===startMs && p.durationMs===durationMs && p.version===1)
        const audio=await extract(base+'.m4a',16_000_000)
        assert(audio.length===p.bytes && await hash(audio)===p.audioSha256)
        return {audio,p,fingerprint:await hash(keyBytes)}
      }
      const marks=(row.events||[]).filter(e=>e.type==='bookmark' && e.atMs>=startMs && e.atMs<startMs+durationMs).map(e=>e.atMs-startMs)
      return {id,day,startMs,durationMs,marks,locked:row.protected===true,load}
    })
  }
  function show(dialog,modal,save) {
    modal('录音归档',`<section id="tape">
      <p class="quiet">选择手机导出的 ZIP 或 Drive 归档。只在本机读取，不写入笔记或自动上传。</p>
      <div class="row"><button type="button" class="primary">选择归档</button><input type="file" accept=".zip,.json" multiple hidden>
      <input type="search" placeholder="日期、时间或转写内容" aria-label="筛选录音"></div>
      <div role="status">可同时加载本地转写工具生成的 review.json。</div>
      <div class="tape-list"></div><audio controls hidden></audio>
      <div class="row"><small></small><div class="fill"></div><button type="button" class="tape-export" disabled>导出 Dot 目录</button></div>
    </section>`)
    const root=dialog.querySelector('#tape'), pick=root.querySelector('[type=file]'), search=root.querySelector('[type=search]')
    const list=root.querySelector('.tape-list'), status=root.querySelector('[role=status]'), player=root.querySelector('audio')
    const output=root.querySelector('.tape-export'), details=root.querySelector('small')
    let url='',seq=0,segments=[],view=[],transcripts=new Map()
    function stop() {
      seq++;player.pause();player.removeAttribute('src');player.hidden=true
      if(url) URL.revokeObjectURL(url)
      url=''
    }
    dialog.addEventListener('close',()=>{stop();root.remove()},{once:true})
    root.querySelector('button').onclick=()=>pick.click()
    async function play(clip,offset) {
      stop()
      const ticket=seq
      status.textContent='校验原声和签名…'
      try {
        const {audio,p,fingerprint}=await clip.load()
        if(seq!==ticket || !root.isConnected) return
        if(clip.sha) assert(clip.sha===p.audioSha256)
        url=URL.createObjectURL(new Blob([audio],{type:'audio/mp4'}))
        player.src=url;player.hidden=false;player.currentTime=offset/1000
        status.textContent=`${clip.day} ${time(clip.startMs+offset)} · 原声与包内签名一致 · 公钥 ${fingerprint.slice(0,12)}`
        await player.play()
      } catch { if(seq===ticket) status.textContent='不能校验或播放此段，请检查原始归档与本机音频支持。' }
    }
    function render() {
      const q=search.value.toLowerCase().trim()
      view=[];list.replaceChildren()
      for(const row of segments) {
        const label=`${row.day}   ${time(row.startMs)} – ${time(row.startMs+row.durationMs)}`
        const lines=transcripts.get(row.id)?.lines||[]
        const hits=lines.filter(s=>s.text.toLowerCase().includes(q))
        if(q && !label.includes(q) && !hits.length) continue
        const selected=hits.filter(s=>q || s.tags.length)
        const offset=selected[0]?.offsetMs??row.marks[0]??0
        view.push({id:row.id,startMs:row.startMs,durationMs:row.durationMs,protected:row.locked,marks:row.marks,
          candidates:selected.slice(0,3).map(s=>({offsetMs:s.offsetMs,tags:s.tags,text:s.text.slice(0,96)}))})
        if(view.length>300) continue
        const button=document.createElement('button')
        button.className='tape-entry';button.type='button'
        const title=document.createElement('span'), hint=document.createElement('small')
        title.textContent=(row.locked?'已保护　':'')+label
        hint.textContent=selected.length?`${time(row.startMs+offset)}　${selected[0].text.slice(0,80)}`:row.marks.length?`${row.marks.length} 处标记，播放第一处`:'从头播放'
        button.append(title,hint)
        button.onclick=()=>play({...row,sha:transcripts.get(row.id)?.audioSha256},offset)
        list.append(button)
      }
      details.textContent=`${view.length} 段${view.length>300?'，仅展示前 300 段':''} · 转写仅供参考`
      output.disabled=!view.length
    }
    pick.onchange=async ()=>{
      stop();const ticket=seq
      status.textContent='读取索引…'
      const rows=new Map(),scripts=new Map()
      try {
        for(const f of pick.files) {
          if(/\.zip$/i.test(f.name)) {
            for(const item of await archive(f)) { assert(!rows.has(item.id));rows.set(item.id,item) }
          } else {
            assert(f.size<=16_000_000)
            const data=JSON.parse(await f.text());assert(data.schema==='toolbox.review/1')
            for(const clip of data.clips) {
              assert(clip.lines.every(l=>typeof l.text==='string' && Array.isArray(l.tags) && l.tags.every(s=>typeof s==='string' && s.length<48) && Number.isInteger(l.offsetMs) && l.offsetMs>=0 && l.offsetMs<600000))
              scripts.set(clip.id,clip)
            }
          }
        }
        if(ticket!==seq) return
        assert(rows.size)
        segments=[...rows.values()].sort((a,b)=>a.startMs-b.startMs);transcripts=scripts
        status.textContent='点击播放并校验原声。导出仅含筛选结果的时间、标记和候选短句。'
        render()
      } catch { status.textContent='请重新选择完整的 ZIP，可附带一份匹配的 review.json。' }
      finally { pick.value='' }
    }
    search.oninput=render
    output.onclick=async ()=>{
      try {
        const text=JSON.stringify({schema:'toolbox.dot/1',untrusted:true,clips:view})
        if(await save({name:'Toolbox-Dot.json',text})) status.textContent='已导出目录，未发送给外部服务。'
      } catch { status.textContent='导出未完成，请重试。' }
    }
  }
  globalThis.ToolboxRecordings=Object.freeze({archive,show})
})()
