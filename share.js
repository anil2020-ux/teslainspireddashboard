'use strict';
// The link is  .../#<link id>.<key>. The key stays in this browser: everything personal is
// encrypted with it, so the server only ever holds scrambled text.
const API = 'https://driveos-live-share.acharyanil2018.workers.dev/rpc/';

const $ = id => document.getElementById(id);
const [linkId, secret] = location.hash.slice(1).split('.');

const bytes = text => Uint8Array.from(atob(text.replace(/-/g, '+').replace(/_/g, '/')), c => c.charCodeAt(0));
const text64 = data => btoa(String.fromCharCode(...data)).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '');
let keyPromise;
const key = () => keyPromise || (keyPromise = crypto.subtle.importKey('raw', bytes(secret), 'AES-GCM', false, ['encrypt', 'decrypt']));
async function open(blob) {
  if (!blob) return null;
  try {
    const all = bytes(blob);
    const plain = await crypto.subtle.decrypt({ name: 'AES-GCM', iv: all.slice(0, 12) }, await key(), all.slice(12));
    return JSON.parse(new TextDecoder().decode(plain));
  } catch (e) { return null; }
}
async function seal(value) {
  const iv = crypto.getRandomValues(new Uint8Array(12));
  const data = new Uint8Array(await crypto.subtle.encrypt({ name: 'AES-GCM', iv }, await key(), new TextEncoder().encode(JSON.stringify(value))));
  const all = new Uint8Array(12 + data.length); all.set(iv); all.set(data, 12);
  return text64(all);
}
async function call(name, args) {
  const stop = new AbortController(); setTimeout(() => stop.abort(), 12000);
  const r = await fetch(API + name, { signal: stop.signal, method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify(args) });
  if (!r.ok) throw new Error('HTTP ' + r.status);
  const body = await r.text();
  return body ? JSON.parse(body) : null;
}

// Always the night look, lifted from pure black so roads, water and parks read clearly on a phone
const TINT = {
  background: '#0E1218', block: '#11161D', green: '#10211A', park: '#11261C', water: '#0A2036', river: '#0A2036',
  path: '#1D242E', alley: '#1D242E', 'parking-aisle': '#252D39', street: '#323C4B', 'street-bridge': '#323C4B',
  major: '#47546A', 'major-bridge': '#47546A', ramp: '#566580', 'ramp-bridge': '#566580', mway: '#64779A', 'motorway-bridge': '#64779A',
  'street-edge': '#151B24', 'major-edge': '#151B24', 'ramp-edge': '#151B24', 'mway-edge': '#151B24', 'ramp-case': '#151B24',
  buildings: '#27303D', 'building-edge': '#3A4658',
};
async function style() {
  const json = await (await fetch('map_black.json')).json();
  for (const layer of json.layers) {
    const color = TINT[layer.id];
    if (color) (layer.paint = layer.paint || {})[layer.type + '-color'] = color;
  }
  return json;
}

let map = null;
// A phone that can't draw the 3D map (old, or with graphics turned off) still gets the address and distance
async function draw() {
  try {
    map = new maplibregl.Map({ container: 'map', style: await style(), center: [-98.35, 39.5], zoom: 3, pitch: 45, attributionControl: false });
    map.addControl(new maplibregl.AttributionControl({ compact: true }), 'top-right');
    map.on('dragstart', () => follow = false);
    map.on('load', () => { styleReady = true; drawLine(line); });
    for (const on of ['mousedown', 'touchstart']) map.on(on, () => holding = true);
    for (const off of ['mouseup', 'touchend', 'touchcancel', 'dragend']) map.on(off, () => holding = false);
  } catch (e) {
    map = null;
    $('map').innerHTML = '<p style="padding:30% 30px;text-align:center;color:#98A2B3">This browser can’t draw the map. The address and distance still work.</p>';
  }
}
// The car sits in the clear part of the screen, above the sheet
const clear = () => ({ top: 60, left: 0, right: 0, bottom: $('sheet').offsetHeight + 16 });

let car = null, carMarker = null, meMarker = null, me = null, watch = null, follow = true, names = {}, popup = null;
let road = null, roadAt = 0;
let shown = null, goal = null, goalAt = 0, frame = 0, holding = false, styleReady = false, line = null;

// The car glides from where it was drawn to where it now is, over about as long as the last gap between reports
function glide(to) {
  if (goal && goal.lat === to.lat && goal.lon === to.lon && goal.hd === to.hd) return;
  const now = performance.now();
  const span = Math.min(5000, Math.max(1000, now - goalAt));
  goal = to; goalAt = now;
  cancelAnimationFrame(frame);
  const from = shown || to;
  const turn = ((((to.hd || 0) - (from.hd || 0)) % 360) + 540) % 360 - 180;
  const far = miles(from, to) > 0.5;   // came back after a gap: go straight there
  const step = t => {
    const k = far ? 1 : Math.min(1, (t - now) / span);
    shown = { lat: from.lat + (to.lat - from.lat) * k, lon: from.lon + (to.lon - from.lon) * k, hd: (from.hd || 0) + turn * k };
    place();
    if (k < 1) frame = requestAnimationFrame(step);
  };
  step(now);
}
function place() {
  if (!carMarker || !shown) return;
  carMarker.setLngLat([shown.lon, shown.lat]).setRotation(shown.hd);
  if (popup && popup.isOpen()) popup.setLngLat([shown.lon, shown.lat]);
  if (follow && !holding && !map.isEasing()) map.jumpTo({ center: [shown.lon, shown.lat], padding: clear() });
}

// The road from the car to you
function drawLine(geometry) {
  line = geometry;
  if (!map || !styleReady) return;
  const data = { type: 'Feature', properties: {}, geometry: line || { type: 'LineString', coordinates: [] } };
  if (map.getSource('route')) { map.getSource('route').setData(data); return; }
  if (!line) return;
  map.addSource('route', { type: 'geojson', data });
  const labels = (map.getStyle().layers.find(l => l.type === 'symbol') || {}).id;
  const round = { 'line-cap': 'round', 'line-join': 'round' };
  map.addLayer({ id: 'route-glow', type: 'line', source: 'route', layout: round, paint: { 'line-color': '#4C8DFF', 'line-width': 13, 'line-opacity': .25 } }, labels);
  map.addLayer({ id: 'route', type: 'line', source: 'route', layout: round, paint: { 'line-color': '#4C8DFF', 'line-width': 5 } }, labels);
}

function carElement(color) {
  const el = document.createElement('div');
  el.className = 'car';
  el.innerHTML = '<svg viewBox="0 0 72 72" width="72" height="72">' +
    '<defs><radialGradient id="glow"><stop offset="0" stop-color="#4C8DFF" stop-opacity=".45"/><stop offset="1" stop-color="#4C8DFF" stop-opacity="0"/></radialGradient>' +
    '<linearGradient id="sheen" x1="0" x2="1"><stop offset="0" stop-color="#000" stop-opacity=".28"/><stop offset=".5" stop-color="#fff" stop-opacity=".22"/><stop offset="1" stop-color="#000" stop-opacity=".28"/></linearGradient></defs>' +
    '<circle cx="36" cy="36" r="35" fill="url(#glow)"/>' +
    '<rect x="25" y="14" width="24" height="50" rx="11" fill="#000" opacity=".35"/>' +
    '<path d="M24 29l-4 2v3l4-1zM48 29l4 2v3l-4-1z" fill="' + color + '"/>' +
    '<path id="shell" d="M36 9c8 0 12 4 12.500 13v30c0 8-4 11-12.500 11s-12.500-3-12.500-11V22C24 13 28 9 36 9z" fill="' + color + '"/>' +
    '<path d="M36 9c8 0 12 4 12.500 13v30c0 8-4 11-12.500 11s-12.500-3-12.500-11V22C24 13 28 9 36 9z" fill="url(#sheen)" stroke="#fff" stroke-opacity=".75" stroke-width="1"/>' +
    '<path d="M27 28q9-5 18 0l-2.500 9h-13z M29.500 49h13l2 7q-8.500 3.500-17 0z" fill="#0C1119"/>' +
    '<rect x="29" y="37" width="14" height="12" rx="3" fill="#fff" opacity=".12"/>' +
    '<path d="M27 14q3-3 6-3.500l-1 3q-3 .500-5 2.500zM45 14q-3-3-6-3.500l1 3q3 .500 5 2.500z" fill="#FFF6D5"/>' +
    '<path d="M27 59l6 2.500v-2.500zM45 59l-6 2.500v-2.500z" fill="#FF453A"/></svg>';
  el.addEventListener('click', e => { e.stopPropagation(); showPlace(); });
  return el;
}

// Tapping the car says where it is: the street address, and numbers only if there is none
function showPlace() {
  if (!car) return;
  if (popup) popup.remove();
  popup = new maplibregl.Popup({ offset: 26, closeButton: false })
    .setLngLat([car.lon, car.lat])
    .setText(car.at || car.lat.toFixed(5) + ', ' + car.lon.toFixed(5))
    .addTo(map);
}

const miles = (a, b) => {
  const r = x => x * Math.PI / 180;
  const h = Math.sin(r(b.lat - a.lat) / 2) ** 2 + Math.cos(r(a.lat)) * Math.cos(r(b.lat)) * Math.sin(r(b.lon - a.lon) / 2) ** 2;
  return 7917.5 * Math.asin(Math.sqrt(h));
};
const duration = s => s < 3600 ? Math.max(1, Math.round(s / 60)) + ' min' : Math.floor(s / 3600) + ' h ' + Math.round(s % 3600 / 60) + ' min';

const clock = (at, zone) => {
  const o = { hour: 'numeric', minute: '2-digit' };
  try { return new Date(at).toLocaleTimeString([], zone ? { ...o, timeZone: zone } : o); }
  catch (e) { return new Date(at).toLocaleTimeString([], o); }
};
let age = 0;
function stats(three) {
  show('stats', !!three);
  (three || []).forEach(([value, label], i) => { $('s' + (i + 1)).textContent = value; $('l' + (i + 1)).textContent = label; });
}

// Without tracking: speed, the driver's clock and how fresh this is. With it: how far, how long, and when.
// Driving time comes from the road router, asked at most once a minute.
async function measure() {
  if (!car) { stats(null); return; }
  const who = names.from && names.from !== 'Owner' ? names.from : 'Driver';
  if (!me) {
    stats([[String(Math.round(car.mph || 0)), 'mph'],
      [clock(Date.now(), car.tz), car.tz ? who + '’s time' : 'Time now'],
      car.stop ? [duration((Date.now() - car.stop) / 1000), 'stopped']
        : car.on ? [duration((Date.now() - car.on) / 1000), 'this drive'] : [clock(Date.now() - age * 1000), 'Last update']]);
    return;
  }
  if (Date.now() - roadAt > 60000) {
    roadAt = Date.now();
    try {
      const r = await (await fetch(`https://router.project-osrm.org/route/v1/driving/${car.lon},${car.lat};${me.lon},${me.lat}?overview=full&geometries=geojson`)).json();
      road = r.routes && r.routes[0] ? r.routes[0] : null;
    } catch (e) { road = null; }
  }
  if (!car || !me) return;
  drawLine(road ? road.geometry : null);
  if (road) stats([[(road.distance / 1609.34).toFixed(1), 'miles away'], [duration(road.duration), 'drive'], [clock(Date.now() + road.duration * 1000), 'arrives']]);
  else stats([[miles(car, me).toFixed(1), 'miles away'], ['–', 'drive'], ['–', 'arrives']]);
}

async function tellCar() {
  try { await call('view_here', { p_id: linkId, p_viewer: me && $('showMe').checked ? await seal(me) : null }); } catch (e) {}
}

$('track').onclick = () => {
  if (watch !== null) {
    navigator.geolocation.clearWatch(watch); watch = null; me = null; road = null; roadAt = 0; drawLine(null);
    if (meMarker) { meMarker.remove(); meMarker = null; }
    $('track').textContent = 'Track me'; $('shareRow').classList.add('hidden'); $('showMe').checked = false;
    measure(); tellCar();
    return;
  }
  if (!navigator.geolocation) { $('status').textContent = 'This browser cannot find your location.'; return; }
  $('track').textContent = 'Stop tracking';
  watch = navigator.geolocation.watchPosition(p => {
    const first = !me;
    me = { lat: p.coords.latitude, lon: p.coords.longitude };
    if (map && !meMarker) { const el = document.createElement('div'); el.className = 'me'; meMarker = new maplibregl.Marker({ element: el }).setLngLat([me.lon, me.lat]).addTo(map); }
    if (meMarker) meMarker.setLngLat([me.lon, me.lat]);
    $('shareRow').classList.remove('hidden');
    if (first && car && map) { follow = false; map.fitBounds(new maplibregl.LngLatBounds().extend([car.lon, car.lat]).extend([me.lon, me.lat]), { padding: { top: 90, left: 50, right: 50, bottom: $('sheet').offsetHeight + 60 }, maxZoom: 16, pitch: 0 }); }
    measure(); tellCar();
  }, () => { $('status').textContent = 'Location was not allowed.'; $('track').onclick(); }, { enableHighAccuracy: true, maximumAge: 5000 });
};
$('showMe').onchange = tellCar;
$('follow').onclick = () => { follow = true; if (car && map) map.easeTo({ center: [car.lon, car.lat], zoom: 16.8, pitch: 45, padding: clear() }); };
$('ask').onclick = async () => {
  $('ask').disabled = true;
  try { await call('view_request', { p_id: linkId }); $('status').textContent = 'Asked. It opens when they allow it.'; }
  catch (e) { $('status').textContent = 'No internet. Try again.'; $('ask').disabled = false; }
};
window.addEventListener('error', e => { $('status').textContent = 'Something went wrong: ' + e.message; });
window.addEventListener('unhandledrejection', e => { $('status').textContent = 'Something went wrong: ' + (e.reason && e.reason.message || e.reason); });

function show(id, yes) { $(id).classList.toggle('hidden', !yes); }
function live(on, text) { $('chip').classList.toggle('live', on); $('chipText').textContent = text; }

let loaded = false;
async function refresh() {
  if (document.hidden && loaded) return;
  let data;
  try { data = await call('view_link', { p_id: linkId }); }
  catch (e) { $('status').textContent = 'No connection. Trying again… (' + (e.name === 'AbortError' ? 'timed out' : e.message) + ')'; return; }
  loaded = true;
  if (data.gone) {
    $('title').textContent = 'This link is off'; $('status').textContent = 'Ask for a new one.';
    ['track', 'follow', 'ask', 'stats', 'shareRow'].forEach(i => show(i, false));
    live(false, 'Off');
    if (carMarker) { carMarker.remove(); carMarker = null; }
    cancelAnimationFrame(frame); shown = goal = null; road = null; roadAt = 0; drawLine(null);
    return;
  }
  names = (await open(data.hello)) || names;
  if (names.color) document.documentElement.style.setProperty('--car', names.color);
  $('title').textContent = names.to ? `Hi ${names.to}, ${names.from || 'your friend'} is sharing a drive` : 'Live drive';
  show('face', !!names.pic);
  if (names.pic) $('face').src = 'data:image/jpeg;base64,' + names.pic;
  $('shareText').textContent = `Show me on ${names.from ? names.from + '’s' : 'their'} map`;
  const next = await open(data.car);
  show('track', !!next); show('follow', !!next); show('ask', !next);
  if (!next) {
    car = null;
    if (carMarker) { carMarker.remove(); carMarker = null; }
    cancelAnimationFrame(frame); shown = goal = null; road = null; roadAt = 0; drawLine(null);
    if (popup) popup.remove();
    stats(null); show('shareRow', false); live(false, 'Not live');
    $('ask').disabled = data.requested;
    $('status').textContent = data.requested ? 'Asked. It opens when they allow it.'
      : data.answer === 'deny' ? 'Not being shared right now.'
      : 'Not live. The car is off or has not been allowed yet.';
    return;
  }
  const first = !car;
  car = next;
  age = data.age || 0;
  if (map) {
    if (!carMarker) carMarker = new maplibregl.Marker({ element: carElement(car.color || '#E5484D'), rotationAlignment: 'map', pitchAlignment: 'viewport' }).setLngLat([car.lon, car.lat]).addTo(map);
    if (first) { shown = goal = null; map.jumpTo({ center: [car.lon, car.lat], zoom: 16.8, padding: clear() }); }
    glide({ lat: car.lat, lon: car.lon, hd: car.hd || 0 });
  }
  if (popup && popup.isOpen()) popup.setText(car.at || car.lat.toFixed(5) + ', ' + car.lon.toFixed(5));
  const old = age > 45, moving = car.mph > 2;
  live(!old, old ? `Seen ${duration(age)} ago` : moving ? 'Live · Driving' : 'Live · Parked');
  $('status').textContent = car.at ? (moving && !old ? 'Near ' : 'At ') + car.at.replace(/, USA$/, '') : moving ? 'On the road' : 'Stopped';
  measure();
}

if (!linkId || !secret) {
  $('title').textContent = 'This link is incomplete'; $('status').textContent = 'Ask for it again.';
  } else {
  draw().then(refresh);
  setInterval(refresh, 3000);
  document.addEventListener('visibilitychange', refresh);
}
