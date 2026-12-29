'use strict';
// The link is  .../#<link id>.<key>. The key stays in this browser: everything personal is
// encrypted with it, so the server only ever holds scrambled text.
const API = 'https://fwzejwrwxhobpalnaisw.supabase.co/rest/v1/rpc/';
const PUBLIC_KEY = 'sb_publishable_8wQT12gFDOvNyIoWmGvBkw_RzD2fnZ-';   // meant to be public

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
  const r = await fetch(API + name, { signal: stop.signal, method: 'POST', headers: { apikey: PUBLIC_KEY, 'Content-Type': 'application/json' }, body: JSON.stringify(args) });
  if (!r.ok) throw new Error('HTTP ' + r.status);
  const body = await r.text();
  return body ? JSON.parse(body) : null;
}

const day = matchMedia('(prefers-color-scheme: light)').matches;
// A phone that can't draw the 3D map (old, or with graphics turned off) still gets the address and distance
let map;
try {
  map = new maplibregl.Map({ container: 'map', style: day ? 'map_day.json' : 'map_black.json', center: [-98.35, 39.5], zoom: 3, pitch: 55, attributionControl: { compact: true } });
} catch (e) {
  map = null;
  document.getElementById('map').innerHTML = '<p style="padding:45% 30px;text-align:center;color:#B4BCC6">This browser can’t draw the map. The address and distance still work.</p>';
}

let car = null, carMarker = null, meMarker = null, me = null, watch = null, follow = true, names = {}, popup = null;
let road = null, roadAt = 0;

function carElement(color) {
  const el = document.createElement('div');
  el.className = 'car';
  el.innerHTML = '<svg viewBox="0 0 46 46" width="46" height="46"><circle cx="23" cy="23" r="22" fill="var(--accent)" opacity=".2"/>' +
    '<rect x="14" y="7" width="18" height="32" rx="8" fill="' + color + '" stroke="#fff" stroke-width="1.5"/>' +
    '<path d="M17 16q6-4 12 0l-2 6h-8z M18 30h10l1 5q-6 2-12 0z" fill="#10141a"/></svg>';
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

// Driving distance and time between the car and the viewer, asked at most once a minute
async function measure() {
  if (!me || !car) { $('numbers').classList.add('hidden'); return; }
  $('numbers').classList.remove('hidden');
  if (Date.now() - roadAt > 60000) {
    roadAt = Date.now();
    try {
      const r = await (await fetch(`https://router.project-osrm.org/route/v1/driving/${car.lon},${car.lat};${me.lon},${me.lat}?overview=false`)).json();
      road = r.routes && r.routes[0] ? r.routes[0] : null;
    } catch (e) { road = null; }
  }
  const who = names.from || 'The driver';
  if (road) {
    $('far').textContent = (road.distance / 1609.34).toFixed(1) + ' mi from you';
    $('eta').textContent = 'About ' + duration(road.duration) + ' by road for ' + who + ' to reach you';
  } else {
    $('far').textContent = miles(car, me).toFixed(1) + ' mi from you';
    $('eta').textContent = 'Straight-line distance';
  }
}

async function tellCar() {
  try { await call('view_here', { p_id: linkId, p_viewer: me && $('showMe').checked ? await seal(me) : null }); } catch (e) {}
}

$('track').onclick = () => {
  if (watch !== null) {
    navigator.geolocation.clearWatch(watch); watch = null; me = null; road = null;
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
    if (first && car && map) { follow = false; map.fitBounds(new maplibregl.LngLatBounds().extend([car.lon, car.lat]).extend([me.lon, me.lat]), { padding: 120, maxZoom: 16, pitch: 0 }); }
    measure(); tellCar();
  }, () => { $('status').textContent = 'Location was not allowed.'; $('track').onclick(); }, { enableHighAccuracy: true, maximumAge: 5000 });
};
$('showMe').onchange = tellCar;
$('follow').onclick = () => { follow = true; if (car && map) map.easeTo({ center: [car.lon, car.lat], zoom: 16.5, pitch: 55 }); };
$('ask').onclick = async () => {
  $('ask').disabled = true;
  try { await call('view_request', { p_id: linkId }); $('status').textContent = 'Asked. It opens when they allow it.'; }
  catch (e) { $('status').textContent = 'No internet. Try again.'; $('ask').disabled = false; }
};
if (map) map.on('dragstart', () => follow = false);
window.addEventListener('error', e => { $('status').textContent = 'Something went wrong: ' + e.message; });
window.addEventListener('unhandledrejection', e => { $('status').textContent = 'Something went wrong: ' + (e.reason && e.reason.message || e.reason); });

function show(id, yes) { $(id).classList.toggle('hidden', !yes); }

let loaded = false;
async function refresh() {
  if (document.hidden && loaded) return;
  let data;
  try { data = await call('view_link', { p_id: linkId }); }
  catch (e) { $('status').textContent = 'No connection. Trying again… (' + (e.name === 'AbortError' ? 'timed out' : e.message) + ')'; return; }
  loaded = true;
  if (data.gone) {
    $('title').textContent = 'This link is off'; $('status').textContent = 'Ask for a new one.';
    ['track', 'follow', 'ask', 'numbers', 'shareRow'].forEach(i => show(i, false));
    if (carMarker) { carMarker.remove(); carMarker = null; }
    return;
  }
  names = (await open(data.hello)) || names;
  if (names.color) document.documentElement.style.setProperty('--car', names.color);
  $('title').textContent = names.to ? `Hi ${names.to}, ${names.from || 'your friend'} is sharing a drive` : 'Live drive';
  $('shareText').textContent = `Show me on ${names.from ? names.from + '’s' : 'their'} map`;
  const next = await open(data.car);
  show('track', !!next); show('follow', !!next); show('ask', !next);
  if (!next) {
    car = null;
    if (carMarker) { carMarker.remove(); carMarker = null; }
    if (popup) popup.remove();
    show('numbers', false); show('shareRow', false);
    $('ask').disabled = data.requested;
    $('status').textContent = data.requested ? 'Asked. It opens when they allow it.'
      : data.answer === 'deny' ? 'Not being shared right now.'
      : 'Not live. The car is off or has not been allowed yet.';
    return;
  }
  const first = !car;
  car = next;
  if (map) {
    if (!carMarker) carMarker = new maplibregl.Marker({ element: carElement(car.color || '#E5484D'), rotationAlignment: 'map', pitchAlignment: 'map' }).setLngLat([car.lon, car.lat]).addTo(map);
    carMarker.setLngLat([car.lon, car.lat]).setRotation(car.hd || 0);
    if (first) map.jumpTo({ center: [car.lon, car.lat], zoom: 16.5 });
    else if (follow) map.easeTo({ center: [car.lon, car.lat], duration: 2500, easing: t => t });
  }
  if (popup && popup.isOpen()) showPlace();
  $('status').textContent = (data.age > 45 ? `Last seen ${duration(data.age)} ago` : car.mph > 2 ? `Driving, ${car.mph} mph` : 'Stopped') + (map || !car.at ? '' : ' near ' + car.at);
  measure();
}

if (!linkId || !secret) {
  $('title').textContent = 'This link is incomplete'; $('status').textContent = 'Ask for it again.';
  ['follow'].forEach(i => show(i, false));
} else {
  refresh();
  setInterval(refresh, 3000);
  document.addEventListener('visibilitychange', refresh);
}
