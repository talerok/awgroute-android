// Local preview only. All displayed values come from this file.
const phase = document.querySelector('#phase')
const states = {
  up: ['Подключено', '01:24:36', 'Отключить VPN'],
  pending: ['Подключение…', 'Ожидание сети', 'Отменить'],
  down: ['Отключено', 'Нажмите, чтобы подключиться', 'Подключить VPN'],
  error: ['Сбой подключения', 'Сервер недоступен', 'Повторить подключение'],
  empty: ['Добавьте профиль', 'Выберите файл AmneziaWG', 'Импортировать профиль']
}
const profiles = [
  ['Амстердам', '10.14.0.2/32'],
  ['Франкфурт', '10.15.0.2/32'],
  ['Хельсинки', '10.16.0.2/32']
]
const conditions = [
  ['Частные сети', 'Локальные IP-адреса'],
  ['.ru, .рф', 'Домен оканчивается на'],
  ['ads.example.org', 'Точное совпадение'],
  ['geoip-ru', 'Набор правил'],
  ['.example.net', 'Домен оканчивается на']
]
const routes = {direct:'Напрямую', vpn:'Через VPN', reject:'Блокировать'}
const fallbackNames = {direct:'напрямую', vpn:'через VPN', reject:'блокировать'}
const tabs = {power:'Туннель', route:'Правила', settings:'Настройки'}
const windows = [...document.querySelectorAll('.device')]
let profile = 0
let fallback = 'vpn'
let decisions = ['direct', 'direct', 'reject', 'direct']
let timer

const icon = name => `<svg aria-hidden="true"><use href="#${name}"/></svg>`
const indicators = `<span class="icons">${icon('wifi')}<i class="signal"></i><i class="battery"></i></span>`
const systemBar = `<div class="sys">10:08${indicators}</div>`
const copy = (title, text) => `<span class="copy"><strong>${title}</strong>${text ? `<small>${text}</small>` : ''}</span>`
const mini = glyph => `<span class="mini">${icon(glyph)}</span>`
const badge = route => `<span class="badge ${route}">${routes[route]}</span>`
const row = (action, start, title, text, end = icon('right')) =>
  `<button class="row" data-do="${action}">${start}${copy(title, text)}${end}</button>`
const contour = Array.from({length: 17}, (_, i) =>
  `<path transform="translate(0 ${i*8})" d="M-5 80 Q34 82 56 41 T165 34 T264 83 T390 3"/>`
).join('')
const terrain = `<svg class="map" viewBox="0 0 380 342" preserveAspectRatio="none" aria-hidden="true">${contour}</svg>`

function tunnel() {
  const [title, detail, action] = states[phase.value]
  const empty = phase.value === 'empty'
  const [name, address] = profiles[profile]
  return `<div class="hero">
      ${terrain}
      <button class="power" data-do="toggle" aria-label="${action}">${icon(empty ? 'plus' : 'power')}</button>
      <h2>${title}</h2><span class="status">${detail}</span>
    </div>
    <div class="card">${empty
      ? row('profiles', mini('file'), 'Импортировать .conf', 'Профиль AmneziaWG')
      : row('profiles', mini('server'), name, address, icon('down'))}</div>
    <div class="card">${row('route', mini('route'), 'Маршрутизация', `${decisions.length} ${decisions.length === 5 ? 'правил' : 'правила'} · Остальное ${fallbackNames[fallback]}`)}</div>
    <div class="meta">AmneziaWG</div>`
}

function rules() {
  return `<h3>Порядок проверки</h3>
    <div class="card">${decisions.map((route, i) =>
      row('edit-' + i, `<span class="number">${i+1}</span>`, ...conditions[i], badge(route))
    ).join('')}</div>
    <p class="note">Срабатывает первое совпавшее правило.</p>
    <h3>Если совпадений нет</h3>
    <div class="card">${row('fallback', mini('route'), 'Остальной трафик', '', badge(fallback))}</div>
    <h3>Наборы правил</h3>
    <div class="card">${row('sets', mini('file'), 'geoip-ru', 'Обновление каждые 7 дней')}</div>`
}

function settings() {
  return `<h3>Подключение</h3>
    <div class="card">${row('profiles', mini('server'), 'Профили', phase.value === 'empty' ? 'Добавить .conf' : profiles[profile][0])}
    ${row('route', mini('route'), 'Маршрутизация', 'Правила и наборы')}</div>
    <h3>Быстрый доступ</h3>
    <div class="card">${row('tile', mini('brand'), 'Плитка AwgRoute', 'Быстрые настройки')}
    ${row('widget', mini('power'), 'Виджет', 'Рабочий стол')}</div>`
}

function renderWindow(device) {
  const tab = device.dataset.tab
  const isTunnel = tab === 'power'
  const title = isTunnel ? icon('brand') + 'AwgRoute' : tabs[tab]
  const add = tab === 'route' ? 'add' : 'profiles'
  const plus = tab === 'settings' ? '' :
    `<button data-do="${add}" aria-label="${isTunnel ? 'Профили' : 'Добавить правило'}">${icon('plus')}</button>`
  device.innerHTML = systemBar + `
    <div class="top"><span class="inline">${title}</span>${plus}</div>
    <div class="page ${isTunnel ? 'tunnel' : ''}">${({power:tunnel,route:rules,settings})[tab]()}</div>
    <nav>${Object.keys(tabs).map(key =>
      `<button data-do="${key}" class="${key === tab ? 'selected' : ''}"><i>${icon(key)}</i>${tabs[key]}</button>`
    ).join('')}</nav>
    <div class="handle"></div>`
}

function surfaces() {
  const [title, , action] = states[phase.value]
  const on = phase.value === 'up'
  const label = phase.value === 'empty' ? 'AwgRoute' : profiles[profile][0]
  return `<div class="scene home">
      <svg class="wallpaper" viewBox="0 0 380 330" preserveAspectRatio="none" aria-hidden="true">
        <circle cx="275" cy="111" r="44" fill="#ffe4a8"/>
        <path d="M0 148 Q45 115 148 157 T380 86V330H0Z" fill="#b46b52"/>
        <path d="M0 119 Q34 118 140 174 T380 120V330H0Z" fill="#8f4844"/>
        <path d="M0 211 Q120 239 242 178 T380 147V330H0Z" fill="#733d3f"/>
        <path d="M0 169 Q88 170 188 230 T380 203V330H0Z" fill="#522e37"/>
        <path d="M0 299 Q68 319 204 261 T380 227V330H0Z" fill="#362631"/>
      </svg>
      ${systemBar}<div class="clock">10:08</div><div class="date">Сб, 19 декабря</div>
      <div class="widget">
        <button class="copy" data-do="open"><strong>${label}</strong><span class="status">${title}</span></button>
        <button class="round" data-do="toggle" aria-label="${action}">${icon('power')}</button>
      </div>
    </div>
    <div class="scene shade">
      <div class="time">10:08 · Сб, 19 дек.${indicators}</div>
      <div class="level"><b>${icon('sun')}</b></div>
      <div class="tiles">
        <div class="tile active">${icon('wifi')}${copy('Интернет', 'Wi-Fi')}</div>
        <button class="tile ${on ? 'active' : ''}" data-do="toggle">${icon('brand')}${copy('AwgRoute', title)}</button>
        <div class="tile">${icon('bluetooth')}${copy('Bluetooth', 'Выкл.')}</div>
        <div class="tile">${icon('flight')}${copy('В самолёте', 'Выкл.')}</div>
      </div>
      ${on || phase.value === 'pending' ? `<div class="alert">${icon('brand')}
        <div><strong>AwgRoute</strong><small>${label} · ${title}</small>
        <button data-do="toggle">${action}</button></div>
      </div>` : ''}
    </div>`
}

function render() {
  document.body.dataset.state = phase.value
  windows.forEach(renderWindow)
  document.querySelector('.surfaces').innerHTML = surfaces()
}

function changeState(state) {
  clearTimeout(timer)
  phase.value = state
  render()
}

function sheet(device, title, body) {
  device.querySelector('.scrim')?.remove()
  device.insertAdjacentHTML('beforeend', `<div class="scrim"><div class="sheet" role="dialog" aria-label="${title}">
    <h2>${title}</h2>${body}
  </div></div>`)
  device.querySelector('.sheet button')?.focus({preventScroll:true})
}

function selectProfile(device) {
  const items = phase.value === 'empty' ? '' : profiles.map(([name, ip], i) =>
    row('select-' + i, mini('server'), name, ip, profile === i ? icon('check') : '')
  ).join('')
  sheet(device, 'Профили', items +
    '<button class="cta" data-do="import">Импортировать .conf</button>')
}

function showRoutes(device, index) {
  const selected = index === 'fallback' ? fallback : decisions[index]
  sheet(device, index === 'fallback' ? 'Остальной трафик' : conditions[index][0],
    Object.keys(routes).map(key => row('set-' + index + '-' + key, '', routes[key], '',
      key === selected ? icon('check') : '')).join(''))
}

function openTunnel() {
  windows[0].dataset.tab = 'power'
  renderWindow(windows[0])
  windows[0].scrollIntoView({block:'nearest'})
}

document.querySelector('main').addEventListener('click', event => {
  const device = event.target.closest('.device') || windows[0]
  const command = event.target.closest('button')?.dataset.do
  if (event.target.matches('.scrim')) event.target.remove()
  if (!command) return
  const [action, index, value] = command.split('-')
  if (action in tabs) {
    device.dataset.tab = action
    return renderWindow(device)
  }
  switch (action) {
    case 'open': return openTunnel()
    case 'toggle':
      if (phase.value === 'empty') {
        if (!event.target.closest('.device')) openTunnel()
        return selectProfile(device)
      }
      if (['up', 'pending'].includes(phase.value)) return changeState('down')
      changeState('pending')
      timer = setTimeout(() => changeState('up'), 850)
      break
    case 'profiles': return selectProfile(device)
    case 'select':
      profile = Number(index)
      return render()
    case 'import':
      return sheet(device, 'Импорт профиля',
        '<p>В макете используется пример файла. Доступ к устройству не требуется.</p>' +
        row('example', mini('file'), 'helsinki.conf', 'Пример', icon('right')))
    case 'example':
      profile = 2
      return changeState('down')
    case 'fallback': return showRoutes(device, 'fallback')
    case 'edit': return showRoutes(device, index)
    case 'add': return showRoutes(device, 4)
    case 'set':
      if (index === 'fallback') fallback = value
      else decisions[index] = value
      return render()
    case 'sets':
      return sheet(device, 'geoip-ru', '<p>Набор IP-адресов России. Обновляется каждые 7 дней.</p><button class="cta" data-do="close">Закрыть</button>')
    case 'tile':
    case 'widget':
      document.querySelector(action === 'tile' ? '.shade' : '.home').scrollIntoView({block:'center'})
      document.querySelector(action === 'tile' ? 'button.tile' : '.round').focus()
      break
    case 'close': return renderWindow(device)
  }
})
document.addEventListener('keydown', event => {
  if (event.key === 'Escape') document.querySelectorAll('.scrim').forEach(el => el.remove())
})
phase.onchange = () => changeState(phase.value)
document.querySelector('#restart').onclick = () => location.reload()
windows[0].dataset.tab = 'power'
windows[1].dataset.tab = 'route'
changeState('up')
