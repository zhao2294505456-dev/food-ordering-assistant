function identityNumberOK(value){
  const number=value.trim().toUpperCase()
  if(!/^[1-9][0-9]{16}[0-9X]$/.test(number) || number.slice(14,17)==='000')return false
  const year=Number(number.slice(6,10)), month=Number(number.slice(10,12)), day=Number(number.slice(12,14))
  const date=new Date(Date.UTC(year,month-1,day))
  const today=new Intl.DateTimeFormat('en-CA',{timeZone:'Asia/Shanghai',year:'numeric',month:'2-digit',day:'2-digit'}).formatToParts(new Date())
  const part=type=>Number(today.find(p=>p.type===type).value)
  if(year<1800 || date.getUTCFullYear()!==year || date.getUTCMonth()!==month-1 || date.getUTCDate()!==day || date.getTime()>Date.UTC(part('year'),part('month')-1,part('day')))return false
  const weights=[7,9,10,5,8,4,2,1,6,3,7,9,10,5,8,4,2]
  return number[17]==='10X98765432'[[...number.slice(0,17)].reduce((sum,n,i)=>sum+Number(n)*weights[i],0)%11]
}
const labels = {NONE:'待提交', PENDING:'审核中', APPROVED:'材料审核通过', REJECTED:'审核未通过'}
function showHistory(container,events){
  const title=document.createElement('h3'); title.textContent='提交与审核历史'; container.append(title)
  if(!events?.length){const empty=document.createElement('p');empty.textContent='暂无可追溯记录。旧申请在升级前的处理经过无法补录。';container.append(empty);return}
  events.forEach(event=>{
    const line=document.createElement('p')
    line.textContent=`${event.created_at || ''} · ${event.actor_role==='ADMIN'?'管理员':event.actor_role==='SYSTEM'?'迁移快照':'申请人'} ${event.actor_name || event.actor_id} · ${labels[event.status] || event.status} · ${event.reason || ''} · 申请 ${event.ticket}`
    container.append(line)
  })
}
const theme = `<style>
:host{display:block;color:#292520;font:15px/1.75 "PingFang SC","Microsoft YaHei","Noto Sans CJK SC",sans-serif;margin:16px 0}
.checks input{display:inline-block;width:auto;min-height:0;margin-right:8px}.checks label{font-size:14px;line-height:1.7}
section{background:white;border:1px solid #E9E4DD;border-radius:16px;padding:clamp(16px,3vw,28px);overflow-wrap:anywhere}
h2{font-size:20px;margin:0} p{margin:6px 0 16px;color:#6F6962} label{display:block;margin:12px 0;font-weight:600}
input,button,select{box-sizing:border-box;font:inherit;max-width:100%;padding:8px;border:1px solid #d2c9ac;border-radius:8px;background:white}
input{display:block;width:100%}button{cursor:pointer;padding:8px 14px}button:disabled{opacity:.55}button.primary{background:#B84F20;color:#fff;border-color:#B84F20;font-weight:650}
header,.actions{display:flex;align-items:center;justify-content:space-between;gap:8px;flex-wrap:wrap}
b{background:#FFF0E5;padding:2px 10px;border-radius:20px;font-size:13px}.photos{display:grid;grid-template-columns:repeat(auto-fit,minmax(min(180px,100%),1fr));gap:12px}img{width:100%;max-width:280px;display:block;border-radius:8px;margin:6px 0}article{padding:14px 0;border-top:1px solid #E9E4DD}output{display:block;color:#B23832;margin-top:8px}a{color:#B84F20}

[hidden]{display:none!important}button,select,input{min-height:44px}button:focus-visible,input:focus-visible,select:focus-visible,a:focus-visible{outline:3px solid #835a00;outline-offset:2px}
.photos>div{padding:12px;border:1px solid #e9e2ce;border-radius:12px;min-width:0}.detail:not(:empty){background:#faf6e9;padding:12px;margin:0 0 14px;border-radius:10px}
[data-state=APPROVED]{color:#205c44;background:#e9f3ed}[data-state=NONE],[data-state=REJECTED]{color:#B23832;background:#fff3f0}
small{display:block;color:#685e4a}small.error{color:#943f26}.progress{margin:12px 0}
@media(max-width:480px){.actions button{flex:1 1 125px}.photos{grid-template-columns:1fr}input{font-size:16px}}

.desk{background:#fffcf6;padding:clamp(14px,3vw,32px);border-color:#ded7c7}.desk header{border-bottom:1px solid #dfd9c8;padding-bottom:16px}.desk header h2{font-size:clamp(24px,4vw,34px);line-height:1.3;margin:4px 0}.desk h3{font-size:16px;margin:0 0 12px}.desk h4{font-size:23px;margin:10px 0 0}.desk .notice:empty{display:none}.desk .notice{background:#f1f3e4;padding:8px 12px}.totals{display:grid;grid-template-columns:repeat(3,minmax(0,1fr));gap:8px;margin:20px 0 12px}.totals button{background:#fff;text-align:left;padding:10px 14px}.totals button[aria-pressed=true]{border:2px solid #785b18;background:#fff4cf}.totals strong{display:block;font:600 28px/1.2 'Barlow',system-ui}.distribution{display:flex;gap:2px;height:6px;background:#ebe6d9;border-radius:8px;overflow:hidden}.distribution [data-status=PENDING]{background:#e6ad22}.distribution [data-status=APPROVED]{background:#478469}.distribution [data-status=REJECTED]{background:#bd694f}.columns{display:grid;grid-template-columns:minmax(160px,0.85fr) minmax(0,1.65fr);gap:18px;margin-top:20px}.queue,.inspection{min-width:0}.queue label{font-size:13px}.queue label input{margin-top:4px}.matches{max-height:480px;overflow:auto}.applicant{display:block;width:100%;text-align:left;margin:6px 0}.applicant[aria-pressed=true]{box-shadow:inset 4px 0 #d39a15;background:#fff5d6}.inspection{border:1px solid #dfd9c8;border-radius:12px;background:#fff;padding:16px}.desk article{border-top:1px dashed #d8d1c3}.decision{padding:12px;background:#f6f5ef;border-radius:8px}.desk .photos:not(:empty){margin-top:12px}.desk .record{overflow-wrap:anywhere}.desk select{width:100%}@media(max-width:700px){.columns{grid-template-columns:1fr}.matches{max-height:180px}.totals button{padding:8px}}
</style>`
async function mountIdentity(host, api, admin=false, notice=''){
  const root=host.shadowRoot || host.attachShadow({mode:'open'})
  const paths=['front','back']
  const sides=['人像面','国徽面']
  root.innerHTML=theme+'<section aria-live="polite">正在读取材料审核状态…</section>'
  const page=root.querySelector('section')
  try{
    if(admin){
      const rows=await api('overview')
      page.className='desk'
      page.innerHTML=`<header><div><small>校园拼单助手 · 管理端</small><h2>身份材料人工审核台</h2></div><button class="reload">刷新数据</button></header>
        <p class="notice" role="status"></p><div class="totals" aria-label="按认证状态筛选"></div>
        <div class="distribution" aria-hidden="true"></div>
        <div class="columns"><div class="queue"><h3>申请队列</h3><label>搜索申请人<input type="search" placeholder="昵称、用户 ID 或证件尾号"></label><div class="matches"></div></div>
        <div class="inspection"><h3>申请详情</h3><div class="record"></div></div></div>`
      const statuses=['PENDING','APPROVED','REJECTED']
      let filter='PENDING',selected=null
      const search=page.querySelector('[type=search]')
      const queue=page.querySelector('.matches'), record=page.querySelector('.record')
      page.querySelector('.notice').textContent=notice
      page.querySelector('.reload').onclick=()=>mountIdentity(host,api,true)
      for(const status of statuses){
        const count=rows.filter(row=>row.status===status).length
        const tab=document.createElement('button')
        tab.dataset.status=status
        tab.innerHTML='<span></span><strong></strong>'
        tab.querySelector('span').textContent=labels[status]
        tab.querySelector('strong').textContent=count
        tab.onclick=()=>{filter=status;selected=null;draw()}
        page.querySelector('.totals').append(tab)
        if(count){const bar=document.createElement('i');bar.dataset.status=status;bar.style.flex=String(count);page.querySelector('.distribution').append(bar)}
      }
      function draw(){
        page.querySelectorAll('.totals button').forEach(b=>b.setAttribute('aria-pressed',String(b.dataset.status===filter)))
        const term=search.value.trim().toLowerCase()
        const found=rows.filter(row=>row.status===filter && [row.name,row.owner,row.tail].some(value=>String(value??'').toLowerCase().includes(term)))
        const row=found.find(r=>r.ticket===selected)||found[0]
        selected=row?.ticket
        queue.replaceChildren();record.replaceChildren()
        if(!row){queue.textContent=term?'没有匹配的申请':'暂无'+labels[filter]+'申请';record.textContent='当前筛选下没有可查看的申请。';return}
        for(const entry of found){
          const btn=document.createElement('button')
          btn.className='applicant';btn.setAttribute('aria-pressed',String(entry===row))
          btn.innerHTML='<strong></strong><small></small>'
          btn.querySelector('strong').textContent=entry.name||'用户 '+entry.owner
          btn.querySelector('small').textContent='ID '+entry.owner+'　·　尾号 '+entry.tail
          btn.onclick=()=>{selected=entry.ticket;draw()}
          queue.append(btn)
        }
        const badge=document.createElement('b');badge.dataset.state=row.status;badge.textContent=labels[row.status];record.append(badge)
        const heading=document.createElement('h4');heading.textContent=row.name||'用户 '+row.owner;record.append(heading)
        const meta=document.createElement('p');meta.textContent='用户 ID '+row.owner+'　·　证件尾号 '+row.tail;record.append(meta)
        const history=document.createElement('div'),historyButton=document.createElement('button')
        historyButton.textContent='查看提交与审核历史';record.append(historyButton,history)
        historyButton.onclick=async()=>{
          historyButton.disabled=true
          try{const events=await api('history',{ticket:row.ticket});history.replaceChildren();showHistory(history,events)}
          catch(e){history.textContent=e.message || '历史加载失败'}finally{historyButton.disabled=false}
        }
        if(row.status!=='PENDING'){
          const result=document.createElement('p')
          result.className='decision'
          result.textContent=row.status==='APPROVED'?'身份材料已由管理员人工审核通过，不代表已完成官方身份或人脸核验。':'退回原因：'+(row.reason||'未记录')
          record.append(result);return
        }
        const card=document.createElement('article')
        card.innerHTML='<div class="photos"></div><div class="checks" hidden><label><input type="checkbox" class="number-match">已核对填写号码与照片号码一致</label><label><input type="checkbox" class="sides-match">已核对为不同的证件正反面，内容清晰完整，无明显样张或无关图片</label></div><label>退回原因<select><option value="">请选择退回原因</option><option>请核对证件号码</option><option>请核对证件正反面后重新提交</option><option>图片模糊、空白或非本人证件，请重新提交</option><option>历史申请材料不足，请重新提交</option></select></label><div class="actions"><button>退回修改</button><button class="primary" disabled>材料审核通过</button></div><output role="status"></output>'
        const checks=card.querySelector('.checks'), approve=card.querySelector('.primary')
        let materialReady=false
        const canApprove=()=>{approve.disabled=!materialReady || !card.querySelector('.number-match').checked || !card.querySelector('.sides-match').checked}
        checks.onchange=canApprove
        const photos=card.querySelector('.photos')
        const open=document.createElement('button')
        open.textContent='查看申请材料'
        const numberDetail=document.createElement('p')
        numberDetail.className='decision'
        numberDetail.hidden=true
        photos.before(open,numberDetail)
        open.setAttribute('aria-expanded','false')
        open.onclick=async()=>{
          if(!numberDetail.hidden){
            photos.replaceChildren()
            numberDetail.hidden=true
            numberDetail.textContent=''
            materialReady=false;checks.hidden=true;checks.querySelectorAll('input').forEach(input=>input.checked=false);canApprove()
            open.textContent='查看申请材料'
            open.setAttribute('aria-expanded','false')
            return
          }
          open.disabled=true
          try{
            const material=await api('material',{ticket:row.ticket})
            if(!material)throw Error('预览材料已释放，请退回后重新提交')
            if(material.legacy || !material.front || !material.back || !material.number)throw Error('历史申请缺少完整材料，请退回并要求重新提交。不会使用样张代替。')
            paths.forEach((key,i)=>{
              const box=document.createElement('div'),img=document.createElement('img')
              box.textContent=sides[i];img.alt=sides[i];img.src=material[key]
              box.append(img);photos.append(box)
            })
            const label=document.createElement('strong')
            label.textContent='完整身份证号'
            numberDetail.replaceChildren(label)
            const value=document.createElement('span')
            value.style.display='block'
            value.textContent=material.number || '历史申请仅保留尾号 '+row.tail
            numberDetail.append(value)
            numberDetail.hidden=false
            materialReady=true;checks.hidden=false;canApprove()
            open.textContent='收起申请材料'
            open.setAttribute('aria-expanded','true')
          }catch(e){card.querySelector('output').textContent=e.message}
          finally{open.disabled=false}
        }
        card.querySelectorAll('.actions button').forEach((btn,i)=>btn.onclick=async()=>{
          const reason=card.querySelector('select')
          if(i && (approve.disabled || !materialReady))return
          if(!i && !reason.value){
            card.querySelector('output').textContent='请选择原因，让申请人知道要改哪里。'
            reason.focus()
            return
          }
          const buttons=card.querySelectorAll('.actions button');buttons.forEach(b=>b.disabled=true)
          try{await api('review',{ticket:row.ticket,status:i?'APPROVED':'REJECTED',reason:i?'':card.querySelector('select').value,numberMatched:card.querySelector('.number-match').checked,frontBackChecked:card.querySelector('.sides-match').checked});await mountIdentity(host,api,true,i?'材料人工审核通过，处理记录已保存。':'已退回，申请人可查看原因。')}
          catch(e){
            if(e.code==='409'){await mountIdentity(host,api,true,'该申请已由其他管理员处理。');return}
            card.querySelector('output').textContent=e.message;buttons.forEach(b=>b.disabled=false);canApprove()
          }
        })
        record.append(card)
      }
      search.oninput=draw
      draw()
      return
    }
    const state=await api('mine')
    page.innerHTML='<header><h2>材料审核进度</h2><b></b></header><p>由管理员人工审核本人提交的身份材料；未接入官方身份核验或人脸识别。账号登录不等于身份或校园身份认证。提交的证件材料不向其他普通用户展示。</p><div class="detail"></div>'
    if(!Object.hasOwn(labels,state.status))throw new Error('审核状态暂不可用，请重新加载')
    page.querySelector('b').textContent=labels[state.status]
    page.querySelector('b').dataset.state=state.status
    const detail=page.querySelector('.detail')
    if(state.status!=='NONE'){detail.textContent='证件尾号 '+state.tail+' · '+(state.status==='REJECTED'?'退回原因：'+(state.reason||'请重新核对材料')+'。修改后可重新提交。':state.status==='PENDING'?'已提交，等待管理员人工审核。':'身份材料人工审核已通过。')}
    const refresh=document.createElement('button');refresh.textContent='刷新审核状态';refresh.onclick=()=>mountIdentity(host,api)
    if(['PENDING','APPROVED'].includes(state.status)){
      page.append(refresh)
      const userHistory=document.createElement('div');page.append(userHistory);showHistory(userHistory,state.history)
      return
    }
    const actions=document.createElement('div');actions.className='actions'
    const opener=document.createElement('button');opener.type='button';opener.className='primary';opener.textContent=state.status==='REJECTED'?'修改后重新提交':'提交材料';opener.setAttribute('aria-expanded','false')
    actions.append(opener,refresh);page.append(actions)
    page.insertAdjacentHTML('beforeend',`<form novalidate hidden>
      <h3>提交本人身份材料</h3><p>请填写18位身份证号码，上传不同的人像面和国徽面。每张支持JPG或PNG，最大2MB，至少600×350像素。</p>
      <label>身份证号码<input maxlength="18" autocapitalize="characters" autocomplete="off" aria-describedby="number-tip" placeholder="请填写本人身份证号码"></label>
      <small id="number-tip">校验出生日期与末位校验码，末位支持X或x。</small>
      <div class="photos"></div>
      <small class="progress" role="status"></small>
      <div class="actions"><button class="primary" type="submit">提交材料审核申请</button><button class="cancel" type="button">取消填写</button></div>
      <output role="status"></output></form>`)
    const form=page.querySelector('form'), number=form.querySelector('input'), output=form.querySelector('output')
    opener.onclick=()=>{form.hidden=false;opener.hidden=true;opener.setAttribute('aria-expanded','true');number.focus()}
    const chosen={}, cards={}
    const validNumber=()=>identityNumberOK(number.value)
    function progress(){
      const missing=[]
      if(!validNumber())missing.push('证件号码')
      paths.forEach((key,i)=>{if(!chosen[key])missing.push(sides[i])})
      form.querySelector('.progress').textContent=missing.length?'还需填写或上传：'+missing.join('、'):'三项资料已齐，可以提交'
    }
    function setNumberError(invalid){
      number.setAttribute('aria-invalid',String(invalid))
      const tip=form.querySelector('#number-tip')
      tip.className=invalid?'error':''
      tip.textContent=invalid?'号码规则校验未通过，请核对出生日期和末位校验码。':'校验出生日期与末位校验码，末位支持X或x。'
    }
    number.oninput=()=>{setNumberError(false);progress()}
    number.onblur=()=>setNumberError(Boolean(number.value)&&!validNumber())
    function photo(key,valid,message,source=''){
      const card=cards[key]
      if(valid)chosen[key]=source
      else delete chosen[key]
      const img=card.querySelector('img')
      img.hidden=!valid
      if(valid)img.src=source
      const tip=card.querySelector('small')
      tip.textContent=message
      tip.className=!valid && message?'error':''
      progress()
    }
    paths.forEach((key,i)=>{
      const box=document.createElement('div')
      cards[key]=box
      box.innerHTML=`<label>${sides[i]}图片<input type="file" accept="image/png,image/jpeg" aria-describedby="tip-${key}"></label>
        <img hidden alt="已选择${sides[i]}"><small id="tip-${key}" role="status"></small>`
      const input=box.querySelector('input')
      input.onchange=()=>{
        const file=input.files[0]
        photo(key,false,'')
        if(!file)return
        if(file.size>2097152){photo(key,false,'图片超过 2 MB，请压缩后重新选择。');return}
        const reader=new FileReader()
        reader.onload=()=>{
          if(input.files[0]!==file)return
          const source=String(reader.result)
          if(!/^data:image\/(png|jpeg);base64,/.test(source)){photo(key,false,'请选择 JPG 或 PNG 图片。');return}
          if(source===chosen[paths[1-i]]){photo(key,false,'正反面不能使用同一张图片。');return}
          const img=new Image()
          img.onload=()=>{
            if(input.files[0]!==file)return
            if(img.naturalWidth*img.naturalHeight>20000000){photo(key,false,'图片分辨率过高，请缩小后上传。');return}
            if(Math.max(img.naturalWidth,img.naturalHeight)<600 || Math.min(img.naturalWidth,img.naturalHeight)<350){photo(key,false,'请上传至少600×350像素的清晰照片。');return}
            photo(key,true,'已选好'+sides[i],source)
          }
          img.onerror=()=>{if(input.files[0]===file)photo(key,false,'图片无法读取，请重新选择。')}
          img.src=source
        }
        reader.onerror=()=>{if(input.files[0]===file)photo(key,false,'读取失败，请重新选择图片。')}
        reader.readAsDataURL(file)
      }
      form.querySelector('.photos').append(box)
    })
    progress()
    form.querySelector('.cancel').onclick=()=>{
      form.reset();paths.forEach(key=>photo(key,false,''));output.textContent='';setNumberError(false)
      form.hidden=true;opener.hidden=false;opener.setAttribute('aria-expanded','false');opener.focus()
    }
    form.onsubmit=async e=>{
      e.preventDefault()
      if(!validNumber()){setNumberError(true);number.focus();return}
      const missing=paths.find(key=>!chosen[key])
      if(missing){
        photo(missing,false,'请先选择本栏照片。')
        cards[missing].querySelector('input').focus()
        return
      }
      const submit=form.querySelector('.primary')
      if(submit.disabled)return
      submit.disabled=true
      form.querySelector('.cancel').disabled=true
      output.textContent='正在提交…'
      try{await api('submit',{number:number.value.trim().toUpperCase(),...chosen});await mountIdentity(host,api)}
      catch(err){output.textContent=err.message || '提交失败，请稍后重试';submit.disabled=false;form.querySelector('.cancel').disabled=false}
    }
    const userHistory=document.createElement('div');page.append(userHistory);showHistory(userHistory,state.history)
  }catch(e){page.textContent=e.message || '加载失败';const b=document.createElement('button');b.textContent='重新加载';b.onclick=()=>mountIdentity(host,api,admin);page.append(b)}
}


export {mountIdentity}
