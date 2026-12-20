const $ = selector => document.querySelector(selector)
const icon = id => `<svg aria-hidden="true"><use href="#${id}"/></svg>`
const designs = [
  ['contour', 'Контур'],
  ['horizon', 'Горизонт'],
  ['mint', 'Мята'],
]
const phases = {
  on: 'VPN включён', off: 'VPN выключен', starting: 'Подключение…',
  waiting: 'Ждём ответ', stopping: 'Отключение…', error: 'Ошибка VPN', empty: 'Добавить профиль',
}
const profile = $('#profile')
const statusSelect = $('#status')
const defaults = () => designs.flatMap(() => ['on','off'])
let samples = defaults()
let choice = 0
let demo = 'on'
const timers = new Map()

// Each SVG instance has its own paint servers, so changing one widget
// never changes the artwork in another.
function terrain() {
  let paths = ''
  for (let i=0; i<32; i++) {
    const t = i/31
    const base = i*5-60
    paths += `<path opacity="${.6+.32*Math.sin(t*3)}"
      d="M75 ${base+48} C155 ${base+52} 140 ${base+6} 204 ${base+10}
      S251 ${base+85-t*61} 289 ${base+80-t*66} S320 ${base-18} 403 ${base-15}"/>`
  }
  return `<svg viewBox="0 0 360 94" preserveAspectRatio="none"><g fill="none" stroke="currentColor" stroke-width=".8">${paths}</g></svg>`
}

function mountain(on,id) {
  const tones = on ? ['#17333d','#559b93','#ffe197','#387574','#27575a','#143f43','#0b3038','#062631'] :
    ['#152540','#727ca3','#eee0cf','#5c678e','#404e77','#293d60','#1e304b','#0e223b']
  const [sky,dusk,sun,far,mid,near,pines,front] = tones
  let seed = 63
  const rand = () => (seed = seed*16807%2147483647)/2147483647
  const stars = Array.from({length:42}, () =>
    `<circle cx="${116+rand()*248}" cy="${rand()*46}" r="${.25+rand()*.72}" fill="#fff" opacity="${.25+rand()*.62}"/>`).join('')
  function forest(fill, base, scale) {
    let path=''
    for (let x=120; x<365; x+=2.4+rand()*2.5) {
      const h=(3+rand()*10)*scale
      const y=base+Math.sin(x*.038-2)*9-Math.max(0,x-285)*.22
      path+=`M${x} ${y-h}l${h*.2} ${h*.6}h${-h*.1}l${h*.23} ${h*.58}v45h${-h*.66}v-45l${h*.23} ${-h*.58}h${-h*.1}Z`
    }
    return `<path fill="${fill}" d="${path}"/>`
  }
  return `<svg viewBox="0 0 360 94" preserveAspectRatio="none">
    <defs>
      <linearGradient id="sky${id}" x2="0" y2="1">
        <stop stop-color="${sky}"/><stop offset=".62" stop-color="${dusk}"/><stop offset="1" stop-color="${sun}"/>
      </linearGradient>
      <radialGradient id="glow${id}"><stop stop-color="${sun}" stop-opacity=".83"/><stop offset="1" stop-color="${sun}" stop-opacity="0"/></radialGradient>
    </defs>
    <path d="M0 0h360v94H0z" fill="url(#sky${id})"/>
    ${stars}
    <g class="celestial">
    <circle cx="238" cy="38" r="52" fill="url(#glow${id})" opacity="${on ? .96 : .32}"/>
    ${on? `<circle cx="238" cy="38" r="17.5" fill="${sun}"/>` :
      '<path d="M242 17a13 13 0 1 0 10 18 13 13 0 0 1-10-18" fill="#fff3d4"/>'}
    </g>
    <path fill="${far}" d="M0 56H95L151 19l17 11 8-2 17 10 10-2 11 6 13-2 14 9 22-12 6 2 17-11 8 3 19-16 21 9 35-20v92H0Z"/>
    <path fill="${mid}" d="M80 61l62-13 31-20 8 3 9-5 23 19 9 2 18 10 27-9 37-21 17 7 39-12v72H80Z"/>
    <path fill="${near}" d="M80 56l50-18 50 7 24 10 16 2 23 7 26-9 14-1 35-20 42-5v70H80Z"/>
    <path fill="${pines}" d="M90 74l31-20 45-3 39 15 34 8 42-16 27 1 52-28v63H90Z"/>
    ${forest(pines,76,.87)}
    <path fill="${front}" d="M70 66l74-9 41 13 40 14 19 3 37-10 42-9 37-14v40H70Z"/>
    ${forest(front,89,1.35)}
  </svg>`
}

function widget(index,phase,id) {
  const [kind] = designs[index]
  const on = phase === 'on'
  const running = on || phase==='starting' || phase==='waiting'
  const empty = phase === 'empty'
  const action = empty ? 'Добавить профиль' : running ? 'Отключить VPN' : phase==='error' ? 'Повторить подключение' : 'Включить VPN'
  const name = empty ? 'AwgRoute' : (profile.value.trim() || 'Амстердам')
  const el=document.createElement('article')
  el.className = 'widget '+kind
  el.dataset.phase = phase
  el.dataset.id = id
  const artwork = index===0 ? terrain() : index===1 ? mountain(on,id) : ''
  const glyph = empty?'plus':phase==='error'?'error':index===2?(on?'check':'dash'):'power'
  const statusIcon = index===0? '<i class="dot"></i>': index===1? icon(phase==='error'?'error':'shield'):''
  el.innerHTML = `
    <div class="art" aria-hidden="true">${artwork}</div>
    ${index===2?'<div class="seal">'+icon('brand')+'</div>':''}
    <button class="copy" data-profile="${index}">
      <strong></strong>
      <span class="state" aria-live="polite">${statusIcon}${phases[phase]}${index===0 && on?'<span class="timer">01:24:36</span>':''}</span>
    </button>
    <button class="toggle" aria-label="${action}" title="${action}" ${phase==='stopping' ? 'disabled':''}>
      <i>${icon(glyph)}</i>
    </button>`
  el.querySelector('strong').textContent=name
  return el
}

function draw(id) {
  const slot = document.getElementById('sample'+id)
  const detail = id==='demo'
  const old = slot.querySelector('.toggle')
  const refocus = old && old===document.activeElement
  slot.replaceChildren(widget(detail?choice:Math.floor(id/2),detail?demo:samples[id],id))
  if (refocus) slot.querySelector('.toggle').focus({preventScroll:true})
  if (detail) statusSelect.value=demo
  else {
    const column = id%2
    const states = samples.filter((_,i)=>i%2===column)
    document.querySelectorAll('.headings h2')[column].textContent =
      new Set(states).size===1 ? phases[states[0]] : 'Разные состояния'
  }
}
function drawAll() { samples.forEach((v,i)=>draw(i)); draw('demo') }
function change(id,phase) {
  clearTimeout(timers.get(id))
  if (id==='demo') demo=phase
  else samples[id]=phase
  draw(id)
}
function toggle(id,phase) {
  if (phase==='empty') { profile.focus();profile.select();return }
  if (phase==='stopping') return
  const stop = ['on','starting','waiting'].includes(phase)
  change(id,stop?'stopping':'starting')
  timers.set(id,setTimeout(()=>{
    if (stop) change(id,'off')
    else {
      change(id,'waiting')
      timers.set(id,setTimeout(()=>change(id,'on'),700))
    }
  },stop?400:550))
}
function show(index,phase='on') {
  choice=index
  $('#detail').hidden=false
  $('#comparison').hidden=true
  document.querySelectorAll('[data-choice]').forEach((btn,i)=>btn.setAttribute('aria-pressed',i===index))
  change('demo',phase)
}
function back() {
  $('#detail').hidden=true
  $('#comparison').hidden=false
  document.querySelector('[data-open="'+choice+'"]').focus({preventScroll:true})
}
$('#rows').innerHTML=designs.map(([kind,name],i)=>`
  <div class="row">
    <button class="design" data-open="${i}"><span>0${i+1}</span><div><strong>${name}</strong><small>На экране ${icon('arrow')}</small></div></button>
    <div class="slot" id="sample${i*2}"></div>
    <div class="slot" id="sample${i*2+1}"></div>
  </div>`).join('')
$('#choices').innerHTML=designs.map(([,name],i)=>`<button data-choice="${i}">${name}</button>`).join('')
statusSelect.innerHTML=Object.entries(phases).map(([v,label])=>`<option value="${v}">${label}</option>`).join('')
$('#placed').innerHTML='<div class="slot" id="sampledemo"></div>'
profile.oninput=drawAll
statusSelect.onchange=()=>change('demo',statusSelect.value)
$('#theme').onclick=()=>{
  const dark=document.body.classList.toggle('dark')
  $('#theme').innerHTML=icon(dark?'sun':'moon')
}
$('#reset').onclick=()=>{
  timers.forEach(clearTimeout)
  timers.clear()
  samples=defaults()
  profile.value='Амстердам'
  demo='on'
  drawAll()
}
$('#back').onclick=back
document.addEventListener('keydown',e=>{ if(e.key==='Escape' && !$('#detail').hidden) back() })
document.addEventListener('click',e=>{
  const btn=e.target.closest('button')
  if(!btn) return
  const node=btn.closest('.widget')
  if(btn.classList.contains('toggle')) toggle(node.dataset.id,node.dataset.phase)
  if(btn.dataset.open!==undefined) show(+btn.dataset.open)
  if(btn.dataset.profile!==undefined) {
    show(+btn.dataset.profile,node.dataset.phase)
    profile.focus()
    profile.select()
  }
  if(btn.dataset.choice!==undefined) show(+btn.dataset.choice,demo)
  if(btn.dataset.width) {
    document.body.classList.toggle('compact',btn.dataset.width==='3')
    document.querySelectorAll('[data-width]').forEach(b=>b.setAttribute('aria-pressed',b===btn))
  }
})
drawAll()
