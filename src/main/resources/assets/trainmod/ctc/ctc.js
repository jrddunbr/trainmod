'use strict';

const $ = id => document.getElementById(id);
const plot = $('plot');
const canvas = $('diagram');
const context = canvas.getContext('2d');
const reducedMotion = window.matchMedia('(prefers-reduced-motion: reduce)');
const routeCommands = new Set(['plan_interlock', 'interlock', 'waive_interlock']);
const leverOrder = new Intl.Collator(undefined, { numeric: true, sensitivity: 'base' });
const colors = { open: '#e6d9ad', occupied: '#ff746b', protected: '#629cfb', out: '#a3e3fa', unknown: '#82928c', outside: '#687b77', alignment: '#788683' };
let panel = null;
let devices = new Map();
let selected = null;
let connected = false;
let pending = false;
let refreshing = false;
let requestNumber = 0;
let hover = null;
let pinned = null;
let diagramKey = '';
let camera = { zoom: 1, x: 0, y: 0 };
let view = { scale: 1, x: 0, y: 0 };
let drag = null;
let selectingRoute = false;
let routeStart = null;
let routePlan = null;

function element(tag, className, text) {
  const node = document.createElement(tag);
  if (className) node.className = className;
  if (text) node.textContent = text;
  return node;
}

function button(text) { return Object.assign(element('button', '', text), { type: 'button' }); }
function formatPosition(position) { return `${position.x}, ${position.y}, ${position.z}`; }
function aspect(device) { return device.aspect.toLowerCase().replaceAll('_', ' ').replace(/^./, char => char.toUpperCase()); }
function color(value) { return `#${value.toString(16).padStart(6, '0')}`; }

async function json(path, options) {
  const response = await fetch(path, { cache: 'no-store', signal: AbortSignal.timeout(6000), ...options });
  const data = await response.json();
  if (!response.ok) throw Object.assign(new Error(data.message || 'The dispatch request failed.'), { waiverRequired: data.waiverRequired });
  return data;
}

async function refresh() {
  const request = ++requestNumber;
  refreshing = true;
  try {
    const data = await json(selected ? `/api/state?tower=${encodeURIComponent(selected)}` : '/api/state');
    if (request !== requestNumber) return;
    connected = true;
    panel = data.panel || null;
    selected = panel?.tower.id || null;
    devices = new Map(panel?.devices.map(device => [device.id, device]));
    document.querySelector('.user').textContent = data.role === 'admin' ? 'Admin' : data.role;
    renderTabs(data.towers);
    const nextKey = panel ? `${selected}/${panel.sections.map(section => JSON.stringify(section.points)).join(';')}` : '';
    if (nextKey !== diagramKey) {
      if (!diagramKey.startsWith(`${selected}/`)) fit();
      diagramKey = nextKey;
    }
    renderPanel();
  } catch (error) {
    if (request !== requestNumber) return;
    connected = false;
    renderPanel();
  } finally {
    if (request === requestNumber) refreshing = false;
  }
}

function setNotice(message, error = false, id = 'notice') {
  const notice = $(id);
  notice.hidden = !message;
  notice.textContent = message;
  notice.dataset.error = error;
}

async function command(action, position, device, selections = {}) {
  if (!selected || !connected || pending) return;
  const tower = selected;
  const reservation = action === 'resume_routing' || action === 'cancel_all_interlocks' && position === 'automatic'
    || action === 'cancel_interlock' && panel?.interlocks.some(route => route.id === position && !route.manual);
  const notice = reservation ? 'reservation-notice'
    : ['cancel_interlock', 'cancel_all_interlocks'].includes(action) ? 'interlock-notice' : 'notice';
  const routeCommand = routeCommands.has(action);
  const routeIsSelected = () => tower === selected && selectingRoute;
  pending = true;
  try {
    renderControls();
    setNotice('', false, notice);
    const options = {
      method: 'POST', headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ tower, action, position, device, ...selections })
    };
    let data = await json('/api/command', options);
    while (data.loading && routeIsSelected()) {
      setNotice(data.message, false, notice);
      await new Promise(resolve => setTimeout(resolve, 400));
      if (!routeIsSelected()) return;
      data = await json('/api/command', options);
    }
    if (tower === selected && (!routeCommand || routeIsSelected())) {
      if (action === 'interlock' || action === 'waive_interlock') cancelInterlock();
      if (action === 'plan_interlock') {
        routePlan = { to: selections.to, waiver: data.waiverRequired, message: data.message };
      }
      setNotice(data.message, false, notice);
    }
  } catch (error) {
    if (tower === selected && (!routeCommand || routeIsSelected())) {
      if (routeCommand && error.waiverRequired) routePlan = { to: selections.to, waiver: true, message: error.message };
      setNotice(error.message, true, notice);
    }
  } finally {
    pending = false;
    await refresh();
  }
}

function renderTabs(towers) {
  const tabs = $('towers');
  const structure = JSON.stringify(towers.map(tower => [tower.id, tower.name, tower.dimension, tower.position]));
  if (tabs.dataset.structure !== structure) {
    const focused = document.activeElement?.dataset.tower;
    tabs.dataset.structure = structure;
    const items = towers.map(tower => {
      const tab = button(tower.name);
      tab.id = `tower-${tower.id}`;
      tab.dataset.tower = tower.id;
      tab.setAttribute('role', 'tab');
      tab.setAttribute('aria-controls', 'panel');
      tab.title = `${tower.dimension} · ${formatPosition(tower.position)}`;
      return tab;
    });
    tabs.replaceChildren(...items);
    if (focused) items.find(tab => tab.dataset.tower === focused)?.focus();
  }
  for (const tab of tabs.children) {
    const active = tab.dataset.tower === selected;
    tab.setAttribute('aria-selected', active);
    tab.tabIndex = active ? 0 : -1;
  }
  if (selected) $('panel').setAttribute('aria-labelledby', `tower-${selected}`);
  else $('panel').removeAttribute('aria-labelledby');
}

function selectTower(tab) {
  if (!tab || tab.dataset.tower === selected) return;
  selected = tab.dataset.tower;
  cancelInterlock();
  panel = null;
  devices = new Map();
  hover = pinned = null;
  $('tooltip').hidden = true;
  for (const item of $('towers').children) {
    item.setAttribute('aria-selected', item === tab);
    item.tabIndex = item === tab ? 0 : -1;
  }
  setNotice('');
  setNotice('', false, 'interlock-notice');
  setNotice('', false, 'reservation-notice');
  fit();
  renderPanel();
  refresh();
}

$('towers').addEventListener('click', event => selectTower(event.target.closest('button[data-tower]')));
$('towers').addEventListener('keydown', event => {
  if (!['ArrowLeft', 'ArrowRight', 'Home', 'End'].includes(event.key)) return;
  const tabs = [...$('towers').children];
  if (!tabs.length) return;
  const index = tabs.indexOf(document.activeElement);
  const next = event.key === 'Home' ? tabs[0] : event.key === 'End' ? tabs.at(-1)
    : tabs[(index + (event.key === 'ArrowRight' ? 1 : -1) + tabs.length) % tabs.length];
  event.preventDefault();
  next.focus();
  selectTower(next);
});

function renderPanel() {
  $('connection').textContent = connected ? 'Live' : requestNumber <= 1 && refreshing ? 'Connecting' : 'Offline';
  $('connection').dataset.state = connected ? 'live' : 'offline';
  const tower = panel?.tower;
  $('tower-name').textContent = tower?.name || (selected ? 'Loading tower' : 'Dispatch panel');
  $('tower-location').textContent = tower ? `${tower.dimension} · ${formatPosition(tower.position)}` : '';
  $('tower-actions').hidden = !tower;
  $('controls').hidden = !tower;
  const detectors = panel?.detectors || [];
  $('defect-detectors').hidden = !detectors.length;
  const detectorList = $('defect-detector-list');
  const reports = detectors.map(detector => {
    const row = element('li');
    const location = formatPosition(detector.position);
    const count = detector.axles ? ` · ${detector.axles} axles` : '';
    const status = detector.alarm ? 'Alarm' : 'Normal';
    const holds = detector.signals.length ? ` · Holding ${detector.signals.join(', ')} at Stop` : '';
    row.textContent = `${detector.name} · ${location} · ${status}${count}${holds}`;
    return row;
  });
  if (reports.map(row => row.textContent).join('\n') !== Array.from(detectorList.children, row => row.textContent).join('\n')) {
    detectorList.replaceChildren(...reports);
  }
  $('active-interlocks').hidden = !tower;
  $('reservations').hidden = !tower;
  $('mode-hint').textContent = tower?.allStop ? 'All Stop is active.' : tower?.manual ? '' : 'Select Manual to operate the levers.';
  $('survey').textContent = panel?.surveying ? 'Surveying distant track…'
    : panel?.missingChunks ? `${panel.missingChunks} track ${panel.missingChunks === 1 ? 'chunk' : 'chunks'} unavailable` : '';
  const diagramAvailable = panel && (panel.sections.length || panel.devices.length);
  $('empty').hidden = Boolean(diagramAvailable);
  $('empty-title').textContent = diagramAvailable ? '' : tower ? 'No track to display'
    : selected ? 'Loading tower' : connected ? 'No CTC towers' : 'Connecting to Minecraft';
  $('empty-note').textContent = tower ? 'Pair signals or switch stands to this tower in Minecraft.'
    : connected && !selected ? 'Place a CTC Board in Minecraft. It will appear here as a tower tab.' : '';
  renderControls();
  updateDetails();
  draw();
}

function makeInstrument(kind, key, positions) {
  const item = element('article', 'instrument');
  item.dataset.key = key;
  item.dataset.kind = kind;
  const name = element('div', 'instrument-name');
  if (kind === 'signal') name.append(element('span', 'lamp'));
  name.append(element('span', 'equipment-name'));
  const lever = element('div', 'lever');
  lever.setAttribute('aria-hidden', 'true');
  lever.append(element('span', 'lever-arm'));
  const row = element('div', 'detents');
  row.setAttribute('role', 'group');
  for (const [position, label] of positions) {
    const control = button(label);
    control.dataset.action = kind;
    control.dataset.position = position;
    row.append(control);
  }
  item.append(name, lever, row, element('div', 'instrument-status'));
  return item;
}

function instruments(container, levers, label, create, update) {
  const key = JSON.stringify(levers.map(lever => lever.key));
  if (container.dataset.structure !== key) {
    container.dataset.structure = key;
    if (levers.length) container.replaceChildren(...levers.map(create));
    else container.replaceChildren(element('p', 'no-levers', label));
  }
  levers.forEach((lever, index) => update(container.children[index], lever));
}

function switchGroups(container, pointLevers, update) {
  const byInterlocking = new Map();
  for (const lever of pointLevers) {
    const { interlockingId, interlocking } = lever.device;
    const id = interlockingId || '';
    if (!byInterlocking.has(id)) byInterlocking.set(id, { id, name: interlocking || 'Ungrouped', levers: [] });
    byInterlocking.get(id).levers.push(lever);
  }
  const groups = [...byInterlocking.values()].sort((a, b) =>
    Number(!a.id) - Number(!b.id) || leverOrder.compare(a.name, b.name) || a.id.localeCompare(b.id));
  const key = JSON.stringify(groups.map(group => group.id));
  if (container.dataset.structure !== key) {
    container.dataset.structure = key;
    container.replaceChildren(...(groups.length ? groups.map(group => {
      const fieldset = element('fieldset', 'switch-group');
      fieldset.append(element('legend', '', group.name), element('div', 'instruments'));
      return fieldset;
    }) : [element('p', 'no-levers', 'No paired switches.')]));
  }
  groups.forEach(({ name, levers }, index) => {
    const group = container.children[index];
    group.firstElementChild.textContent = name;
    levers.sort((a, b) => leverOrder.compare(a.device.name, b.device.name));
    instruments(group.lastElementChild, levers, '', lever => makeInstrument('switch', lever.key,
      [['normal', 'Normal'], ['reverse', 'Reverse']]), update);
  });
}

function renderControls() {
  const locked = !connected || pending;
  for (const control of $('mode').querySelectorAll('button')) {
    control.disabled = locked || !panel;
    control.setAttribute('aria-pressed', Boolean(panel && panel.tower.manual === (control.dataset.position === 'manual')));
  }
  renderInterlock();
  renderActiveInterlocks();
  if (!panel) return;
  const manual = panel.tower.manual && !locked;
  const signalLevers = panel.signalLevers.map(lever => ({ left: devices.get(lever.left), right: devices.get(lever.right),
    key: `${panel.tower.id}/${lever.left || ''}/${lever.right || ''}` }));
  instruments($('signals'), signalLevers, 'No paired signals.', lever => makeInstrument('signal', lever.key,
    [['left', 'Left'], ['stop', 'Stop'], ['right', 'Right']]), (node, { left, right }) => {
    const requests = [left, right].filter(device => device?.requested);
    const active = requests.find(device => device.aspect !== 'STOP') || requests[0] || null;
    const lit = active || [left, right].find(device => device && device.aspect !== 'STOP') || left || right;
    const name = [left?.name, right?.name].filter(Boolean).join(' / ');
    node.dataset.position = active === left ? 'left' : active === right ? 'right' : 'stop';
    node.dataset.device = lit.id;
    node.querySelector('.equipment-name').textContent = name;
    const lamp = node.querySelector('.lamp');
    lamp.style.color = color(lit.lamp);
    lamp.classList.toggle('flashing', lit.flashing);
    node.querySelector('.instrument-status').textContent = requests.length > 1 ? 'Both directions requested'
      : active && lit.aspect === 'STOP' ? 'Clear requested · Stop' : aspect(lit);
    const row = node.querySelector('.detents');
    row.setAttribute('aria-label', `Signal lever ${name}`);
    for (const control of row.children) {
      const side = control.dataset.position;
      const target = side === 'left' ? left : side === 'right' ? right : left?.available ? left : right || left;
      control.disabled = !manual || !target || side !== 'stop' && (!target.operable || target.locked || panel.tower.allStop);
      control.dataset.device = target?.id || '';
      control.setAttribute('aria-pressed', node.dataset.position === side);
      control.setAttribute('aria-label', side === 'stop' ? `Hold ${name} at stop` : `Request clear to the ${side}${target ? ` through ${target.name}` : ''}`);
      control.title = !target ? 'No signal in this direction' : target.status
        || (target.available ? aspect(target) : target.operable ? 'Equipment or track unloaded' : 'Track unavailable');
    }
    node.dataset.operable = manual && !panel.tower.allStop;
  });

  const pointLevers = panel.devices.filter(device => !device.signal && !device.local).map(device => ({ key: device.id, device }));
  switchGroups($('switches'), pointLevers, (node, { device }) => {
    node.dataset.position = device.reversed ? 'reverse' : 'normal';
    node.dataset.operable = manual && device.operable && !device.locked;
    node.dataset.device = device.id;
    const name = device.interlocking ? `${device.interlocking} · ${device.name}` : device.name;
    node.querySelector('.equipment-name').textContent = device.name;
    node.querySelector('.instrument-status').textContent = device.locked ? 'Interlocked' : device.status
      || (!device.available ? device.operable ? 'Equipment or track unloaded' : 'Track unavailable' : '');
    const row = node.querySelector('.detents');
    row.setAttribute('aria-label', `Switch lever ${name}`);
    for (const control of row.children) {
      control.disabled = !manual || !device.operable || device.locked;
      control.dataset.device = device.id;
      control.setAttribute('aria-pressed', node.dataset.position === control.dataset.position);
      control.setAttribute('aria-label', `${name} ${control.textContent}`);
    }
  });
}

function fillPicker(select, options, placeholder) {
  const key = JSON.stringify(options);
  if (key === select.dataset.structure) return;
  select.dataset.structure = key;
  const first = new Option(placeholder, '', true, true);
  first.disabled = true;
  select.replaceChildren(first, ...options.map(([value, label]) => new Option(label, value)));
}

function renderActiveInterlocks() {
  const entries = panel?.interlocks || [];
  const interlocks = entries.filter(route => route.manual), reservations = entries.filter(route => !route.manual);
  $('interlocks-link').textContent = `Interlocks (${interlocks.length})`;
  renderRouteList($('interlock-list'), interlocks, 'interlock');
  renderRouteList($('reservation-list'), reservations, 'reservation');
  $('cancel-all-interlocks').disabled = !connected || pending || !interlocks.length;
  $('cancel-all-reservations').disabled = !connected || pending || !reservations.length;
  $('resume-routing').hidden = !panel?.cancelledInterlocks;
  $('resume-routing').disabled = !connected || pending;
}

function renderRouteList(list, entries, item) {
  const key = JSON.stringify(entries);
  if (list.dataset.structure !== key) {
    list.dataset.structure = key;
    list.replaceChildren(...(entries.length ? entries.map(route => {
      const row = element('article', 'interlock-entry');
      const text = element('div');
      const title = route.signals.join(' / ') || 'Turnout approach';
      text.append(element('strong', '', title), element('p', '', [
        route.train, `${route.blocks} track pieces`, `${route.switches} turnouts`,
        route.entered ? 'Train entered' : '', route.waived ? 'Occupancy waived' : ''
      ].filter(Boolean).join(' · ')));
      const cancel = button(`Cancel ${item}`);
      cancel.className = 'route-button';
      cancel.dataset.action = 'cancel_interlock';
      cancel.dataset.position = route.id;
      cancel.setAttribute('aria-label', `Cancel ${item} ${title}`);
      row.append(text, cancel);
      return row;
    }) : [element('p', 'no-levers', `No active ${item}s.`)]));
  }
  for (const control of list.querySelectorAll('button')) control.disabled = !connected || pending;
}

function renderInterlock() {
  const enabled = connected && panel?.tower.manual && !panel.tower.allStop;
  const held = Boolean(panel?.tower.allStop);
  if (!panel?.tower.manual || held) cancelInterlock();
  $('all-stop').disabled = !connected || pending || held;
  $('all-stop').textContent = held ? 'All Stop active' : 'All Stop';
  $('resume-tower').hidden = !held;
  $('resume-tower').disabled = !connected || pending;
  $('add-interlock').hidden = !panel?.tower.manual || selectingRoute;
  $('add-interlock').disabled = !enabled || pending;
  $('interlock-route').hidden = !selectingRoute;
  canvas.classList.toggle('select-route', selectingRoute);
  if (!selectingRoute) return;
  $('interlock-instruction').textContent = routePlan?.message || (routeStart
    ? `From ${routeStart.label}. Select the destination on the diagram or by name.`
    : 'Select the starting track on the diagram, or choose a train.');
  $('create-interlock').hidden = !routePlan || routePlan.waiver;
  $('waive-interlock').hidden = !routePlan?.waiver;
  $('create-interlock').disabled = $('waive-interlock').disabled = !enabled || pending;
  const trains = new Map(), destinations = new Map();
  for (const section of panel.sections) {
    if (!section.selectable) continue;
    for (const train of section.trains) trains.set(train.id, train.name);
    for (const label of section.stations) {
      const key = label.locationId || label.name;
      if (!destinations.has(key)) destinations.set(key, [JSON.stringify(sectionSelection(section, label.distance / section.length)), label.name]);
    }
  }
  const trainPicker = $('interlock-train'), destinationPicker = $('interlock-destination');
  trainPicker.hidden = Boolean(routeStart) || !trains.size;
  trainPicker.disabled = !enabled || pending;
  fillPicker(trainPicker, [...trains].sort((a, b) => leverOrder.compare(a[1], b[1])), 'Choose starting train');
  destinationPicker.hidden = !routeStart || !destinations.size;
  destinationPicker.disabled = !enabled || pending;
  fillPicker(destinationPicker, [...destinations.values()].sort((a, b) => leverOrder.compare(a[1], b[1])), 'Choose named destination');
}

function cancelInterlock() {
  selectingRoute = false;
  routeStart = null;
  routePlan = null;
}

function sectionSelection(section, along) {
  return { section: section.id, along: Number.isFinite(along) ? Math.max(0, Math.min(1, along)) : .5 };
}

function startInterlock(selection, label) {
  routeStart = { selection, label };
  routePlan = null;
  renderInterlock();
  draw();
}

function planInterlock(to) {
  routePlan = null;
  command('plan_interlock', undefined, undefined, { from: routeStart.selection, to });
}

function createInterlock(waive) {
  if (routePlan) command(waive ? 'waive_interlock' : 'interlock', undefined, undefined,
    { from: routeStart.selection, to: routePlan.to });
}

$('add-interlock').addEventListener('click', () => {
  selectingRoute = true;
  setNotice('');
  renderInterlock();
});
$('cancel-interlock').addEventListener('click', () => { cancelInterlock(); setNotice(''); renderInterlock(); draw(); });
$('create-interlock').addEventListener('click', () => createInterlock(false));
$('waive-interlock').addEventListener('click', () => createInterlock(true));
$('interlock-train').addEventListener('change', event => {
  startInterlock({ train: event.target.value }, event.target.selectedOptions[0].textContent);
  event.target.selectedIndex = 0;
});
$('interlock-destination').addEventListener('change', event => {
  planInterlock(JSON.parse(event.target.value));
  event.target.selectedIndex = 0;
});

document.addEventListener('click', event => {
  const control = event.target.closest('button[data-action]');
  if (control) {
    const { action, position, device } = control.dataset;
    command(action, action === 'signal' && position !== 'stop' ? 'clear' : position, device || undefined);
  } else {
    const lever = event.target.closest('.lever');
    if (!lever) return;
    const bounds = lever.getBoundingClientRect();
    const controls = lever.nextElementSibling.children;
    const detent = Math.min(controls.length - 1, Math.max(0, Math.floor((event.clientX - bounds.left) / bounds.width * controls.length)));
    controls[detent].click();
  }
});

function onInstrument(event) {
  const source = event.target.closest('.instrument');
  if (!source) return;
  hover = { device: event.target.dataset.device || source.dataset.device };
  updateDetails();
  draw();
}

$('controls').addEventListener('focusin', onInstrument);
$('controls').addEventListener('pointerover', onInstrument);
$('controls').addEventListener('pointerleave', () => { hover = null; updateDetails(); draw(); });

function sectionStatus(section, along) {
  const lines = [];
  if (section.restriction) lines.push(section.restriction);
  if (section.occupied) lines.push(section.occupied);
  if (section.external) lines.push('Outside tower');
  if (section.unknown) lines.push(section.occupied ? 'Last known occupancy' : 'Occupancy unknown');
  if (section.unselectedFrom && along < .18 || section.unselectedTo && along > .82) lines.push('Turnout not aligned');
  return lines.length ? lines.join(' · ') : 'Unoccupied';
}

function info(target) {
  if (target?.device) {
    const device = devices.get(target.device);
    if (!device) return null;
    const title = device.interlocking ? `${device.interlocking} · ${device.name}` : device.name;
    const current = device.signal ? aspect(device) : device.reversed ? 'Reverse' : 'Normal';
    const rows = [['Aspect', current], ['Equipment', formatPosition(device.position)], ['Track', `${formatPosition(device.rail)} · Route ${device.route + 1}`]];
    if (!device.signal) rows[0][0] = 'Alignment';
    if (device.signal) rows.push(['Direction', device.side < 0 ? 'Left' : 'Right']);
    if (device.requested) rows.push(['Lever', 'Clear requested']);
    if (device.local || !device.available) rows.push(['Control',
      device.local ? 'Local turnout' : device.operable ? 'Equipment or track unloaded' : 'Unavailable']);
    if (device.status) rows.push(['Status', device.status]);
    return { title, body: device.status || current, rows };
  }
  const section = panel?.sections[target?.section];
  if (!section) return null;
  const distance = target.along * section.length;
  const labels = section.stations.filter(label => label.trackLength === 0 || Math.abs(label.distance - distance) <= label.trackLength / 2);
  const title = labels.length ? [...new Set(labels.map(label => label.name))].join(' / ') : 'Track section';
  const body = sectionStatus(section, target.along);
  return { title, body, rows: [['Status', body], ['Length', `${section.length.toFixed(1)} blocks`]] };
}

function updateDetails() {
  const box = $('details');
  const detail = info(hover || pinned);
  if (!detail) {
    box.replaceChildren(element('p', '', 'Hover over a track section, signal, or turnout.'));
    return;
  }
  const list = element('dl');
  for (const [label, value] of detail.rows) list.append(element('dt', '', label), element('dd', '', value));
  box.replaceChildren(element('strong', '', detail.title), list);
}

function fit() { camera = { zoom: 1, x: 0, y: 0 }; draw(); }

document.querySelector('.zoom').addEventListener('click', event => {
  const control = event.target.closest('[data-zoom]');
  if (!control) return;
  const direction = Number(control.dataset.zoom);
  if (direction === 0) fit();
  else {
    camera.zoom = Math.min(8, Math.max(.5, camera.zoom * (direction > 0 ? 1.32 : 1 / 1.32)));
    draw();
  }
});

function diagramDevices() {
  const labels = [];
  let other = 0;
  const bottom = panel.sections.flatMap(section => section.points).reduce((max, point) => Math.max(max, point.y), 0);
  for (const device of panel.devices) {
    const point = device.point || { x: (other % 10) * 30, y: bottom + 42 + Math.floor(other / 10) * 28 };
    labels.push({ device, point, marker: device.marker || point });
    if (!device.point) other++;
  }
  return labels;
}

function coordinates(point) { return { x: point.x * view.scale + view.x, y: point.y * view.scale + view.y }; }

function polyline(points, stroke, width, dash = []) {
  if (points.length < 2) return;
  context.beginPath();
  points.forEach((point, index) => {
    const p = coordinates(point);
    if (index) context.lineTo(p.x, p.y);
    else context.moveTo(p.x, p.y);
  });
  context.strokeStyle = stroke;
  context.lineWidth = width;
  context.setLineDash(dash);
  context.stroke();
  context.setLineDash([]);
}

function along(points, fraction) {
  const steps = points.slice(1).map((point, i) => Math.hypot(point.x - points[i].x, point.y - points[i].y));
  let left = steps.reduce((sum, step) => sum + step, 0) * Math.max(0, Math.min(1, fraction));
  for (let i = 0; i < steps.length; i++) {
    if (left <= steps[i] && steps[i]) {
      const ratio = left / steps[i];
      return { x: points[i].x + (points[i + 1].x - points[i].x) * ratio,
        y: points[i].y + (points[i + 1].y - points[i].y) * ratio };
    }
    left -= steps[i];
  }
  return points.at(-1);
}

function shortLead(points) {
  const lead = [points[0]];
  let remaining = 12 / view.scale;
  for (let i = 1; i < points.length && remaining > 0; i++) {
    const from = points[i - 1], to = points[i];
    const length = Math.hypot(to.x - from.x, to.y - from.y);
    if (!length) continue;
    const step = Math.min(1, remaining / length);
    lead.push({ x: from.x + (to.x - from.x) * step, y: from.y + (to.y - from.y) * step });
    remaining -= length;
  }
  return lead;
}

function draw() {
  const { width, height } = plot.getBoundingClientRect();
  const density = Math.min(2, window.devicePixelRatio || 1);
  const w = Math.max(1, Math.round(width * density)), h = Math.max(1, Math.round(height * density));
  if (canvas.width !== w || canvas.height !== h) { canvas.width = w; canvas.height = h; }
  context.setTransform(density, 0, 0, density, 0, 0);
  context.clearRect(0, 0, width, height);
  if (!panel) return;
  const markers = diagramDevices();
  const bounds = [...panel.sections.flatMap(section => section.points), ...markers.map(item => item.marker)];
  if (!bounds.length) return;
  const minX = Math.min(...bounds.map(point => point.x)), maxX = Math.max(...bounds.map(point => point.x));
  const minY = Math.min(...bounds.map(point => point.y)), maxY = Math.max(...bounds.map(point => point.y));
  const scale = Math.max(.06, Math.min(3.9, (width - 66) / Math.max(24, maxX - minX),
    (height - 65) / Math.max(24, maxY - minY))) * camera.zoom;
  view = { scale, x: width / 2 - (minX + maxX) / 2 * scale + camera.x,
    y: height / 2 - (minY + maxY) / 2 * scale + camera.y };
  context.lineCap = 'round';
  context.lineJoin = 'round';
  const names = new Set();
  const captions = [];
  for (const [index, section] of panel.sections.entries()) {
    const selected = (hover || pinned)?.section === index || routeStart?.selection.section === section.id;
    const stroke = section.protection === 'PROTECTED' ? colors.protected : section.protection === 'OUT_OF_SERVICE' ? colors.out
      : section.occupied ? colors.occupied : section.unknown ? colors.unknown : section.external ? colors.outside : colors.open;
    polyline(section.points, stroke, selected ? 5 : 3, section.unknown ? [5, 5] : section.external ? [9, 4] : []);
    if (!section.restriction && section.points.length > 1) {
      if (section.unselectedFrom) polyline(shortLead(section.points), colors.alignment, selected ? 5 : 3);
      if (section.unselectedTo) polyline(shortLead([...section.points].reverse()), colors.alignment, selected ? 5 : 3);
    }
    if (section.buffer && section.points.length > 1) {
      const end = coordinates(section.points.at(-1)), from = coordinates(section.points.at(-2));
      const heading = Math.atan2(end.y - from.y, end.x - from.x);
      context.beginPath();
      context.moveTo(end.x - Math.sin(heading) * 5, end.y + Math.cos(heading) * 5);
      context.lineTo(end.x + Math.sin(heading) * 5, end.y - Math.cos(heading) * 5);
      context.stroke();
    }
    for (const label of section.stations) {
      if (names.has(label.name) || !section.points.length) continue;
      names.add(label.name);
      const at = coordinates(along(section.points, section.length ? label.distance / section.length : .5));
      captions.push({ at: { x: at.x, y: at.y + 18 }, text: label.name, color: label.trackLength > 0 ? colors.out : colors.open });
    }
  }

  for (const { device, point, marker } of markers) {
    const center = coordinates(point), at = coordinates(marker);
    const highlighted = (hover || pinned)?.device === device.id;
    if (device.signal) {
      polyline([point, marker], '#758784', 1);
      context.beginPath();
      context.arc(at.x, at.y, highlighted ? 7 : 5.5, 0, 2 * Math.PI);
      context.fillStyle = '#0c1415';
      context.fill();
      if (highlighted) { context.strokeStyle = '#f3cc83'; context.lineWidth = 1.5; context.stroke(); }
      context.beginPath();
      context.arc(at.x, at.y, 3.25, 0, 2 * Math.PI);
      const blink = device.flashing && !reducedMotion.matches && Math.floor(Date.now() / 500) % 2;
      context.fillStyle = blink ? '#53645c' : color(device.lamp);
      context.fill();
    } else {
      context.fillStyle = highlighted ? '#f3cc83' : device.local ? '#849a93' : '#e0c17e';
      context.fillRect(center.x - 3, center.y - 3, 6, 6);
    }
    captions.push({ at: { x: at.x, y: at.y - 10 }, text: device.name, color: device.local ? '#a6b9b8' : '#edf1e7' });
  }
  context.font = '11px ' + getComputedStyle(document.documentElement).getPropertyValue('--mono');
  context.textAlign = 'center';
  const written = [];
  for (const caption of captions) {
    const { x, y } = caption.at;
    const half = context.measureText(caption.text).width / 2;
    if (written.some(other => Math.abs(other.x - x) < half + other.half + 4 && Math.abs(other.y - y) < 12)) continue;
    written.push({ x, y, half });
    context.fillStyle = '#10191a';
    context.fillRect(x - half - 3, y - 10, 2 * half + 6, 13);
    context.fillStyle = caption.color;
    context.fillText(caption.text, x, y);
  }
}

function hit(x, y) {
  if (!panel) return null;
  let best = 10, selected = null;
  for (const { device, marker } of selectingRoute ? [] : diagramDevices()) {
    const at = coordinates(marker);
    const distance = Math.hypot(x - at.x, y - at.y);
    if (distance < best) { best = distance; selected = { device: device.id }; }
  }
  if (selected) return selected;
  best = selectingRoute ? 12 : 8;
  for (const [section, row] of panel.sections.entries()) {
    const path = row.points.map(coordinates);
    const steps = path.slice(1).map((point, i) => Math.hypot(point.x - path[i].x, point.y - path[i].y));
    const length = steps.reduce((sum, step) => sum + step, 0);
    let travel = 0;
    for (const [i, span] of steps.entries()) {
      if (!span) continue;
      const a = path[i], b = path[i + 1];
      const fraction = Math.max(0, Math.min(1, ((x - a.x) * (b.x - a.x) + (y - a.y) * (b.y - a.y)) / (span * span)));
      const distance = Math.hypot(x - a.x - fraction * (b.x - a.x), y - a.y - fraction * (b.y - a.y));
      if (distance < best) { best = distance; selected = { section, along: (travel + fraction * span) / length }; }
      travel += span;
    }
  }
  return selected;
}

function hoverAt(event) {
  const bounds = canvas.getBoundingClientRect();
  const x = event.clientX - bounds.left, y = event.clientY - bounds.top;
  hover = hit(x, y);
  const detail = info(hover);
  const tooltip = $('tooltip');
  tooltip.hidden = !detail;
  if (detail) {
    tooltip.textContent = `${detail.title} · ${detail.body}`;
    tooltip.style.transform = `translate(${Math.max(0, Math.min(x + 12, bounds.width - tooltip.offsetWidth - 4))}px, ${Math.max(0, y - tooltip.offsetHeight - 8)}px)`;
  }
  updateDetails();
  draw();
}

canvas.addEventListener('pointerdown', event => {
  if (event.button !== 0) return;
  drag = { id: event.pointerId, x: event.clientX, y: event.clientY, cameraX: camera.x, cameraY: camera.y, moving: false };
  canvas.setPointerCapture(event.pointerId);
});

canvas.addEventListener('pointermove', event => {
  if (drag?.id === event.pointerId) {
    const dx = event.clientX - drag.x, dy = event.clientY - drag.y;
    if (drag.moving || Math.hypot(dx, dy) > 4) {
      drag.moving = true;
      canvas.dataset.dragging = 'true';
      camera.x = drag.cameraX + dx;
      camera.y = drag.cameraY + dy;
      $('tooltip').hidden = true;
      draw();
      return;
    }
  }
  hoverAt(event);
});

canvas.addEventListener('pointerup', event => {
  if (drag && !drag.moving) {
    hoverAt(event);
    if (!selectingRoute) pinned = hover;
    else if (!pending && connected && hover?.section != null) {
      const section = panel.sections[hover.section];
      if (!section.selectable) setNotice('Choose a surveyed track section.', true);
      else {
        const point = sectionSelection(section, hover.along);
        if (routeStart) planInterlock(point);
        else startInterlock(point, info(hover).title);
      }
    }
  }
  drag = null;
  delete canvas.dataset.dragging;
});
canvas.addEventListener('pointercancel', () => { drag = null; delete canvas.dataset.dragging; });
canvas.addEventListener('pointerleave', () => { hover = null; $('tooltip').hidden = true; updateDetails(); draw(); });
new ResizeObserver(draw).observe(plot);
setInterval(() => { if (!refreshing && !pending) refresh(); }, 1000);
setInterval(() => { if (!reducedMotion.matches && panel?.devices.some(device => device.flashing)) draw(); }, 250);
refresh();
