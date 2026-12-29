// The live share relay. It only ever holds scrambled text: the key lives in the link, never here.
// Deployed by Cloudflare from the cloudflare/ folder on the claude/live-share branch.
// Same five calls as before: POST /rpc/<name> with a JSON body.
import { DurableObject } from 'cloudflare:workers';

const MIN = 60_000;
const MAX_LINKS = 300;
const CORS = {
  'Access-Control-Allow-Origin': '*',
  'Access-Control-Allow-Methods': 'POST, OPTIONS',
  'Access-Control-Allow-Headers': 'Content-Type',
  'Access-Control-Max-Age': '86400',
};

const reply = (body, status = 200) =>
  new Response(JSON.stringify(body), { status, headers: { ...CORS, 'Content-Type': 'application/json', 'Cache-Control': 'no-store' } });

const text = (v, max) => v == null || (typeof v === 'string' && v.length <= max);

async function hash(token) {
  const d = await crypto.subtle.digest('SHA-256', new TextEncoder().encode(token));
  return [...new Uint8Array(d)].map(b => b.toString(16).padStart(2, '0')).join('');
}

export class Relay extends DurableObject {
  constructor(ctx, env) {
    super(ctx, env);
    this.sql = ctx.storage.sql;
    this.sql.exec(`CREATE TABLE IF NOT EXISTS links(
      id TEXT PRIMARY KEY, token_hash TEXT NOT NULL, hello TEXT, car TEXT, car_at INTEGER, live_until INTEGER,
      viewer TEXT, viewer_at INTEGER, seen_at INTEGER, request_at INTEGER, answer TEXT, touched_at INTEGER)`);
  }

  fetch(request) {
    const name = new URL(request.url).pathname.slice(1);
    return request.json().then(body => this[name](body));
  }

  get(id) { return this.sql.exec('SELECT * FROM links WHERE id = ?', id).toArray()[0]; }

  async car_put({ p_id, p_token, p_hello = null, p_car = null, p_answer = null }) {
    if (typeof p_id !== 'string' || p_id.length < 16 || p_id.length > 64 ||
        typeof p_token !== 'string' || p_token.length < 32 || p_token.length > 128 ||
        !text(p_hello, 16000) || !text(p_car, 4000) || !text(p_answer, 16)) return reply({ error: 'bad input' }, 400);
    const th = await hash(p_token);
    const now = Date.now();
    let r = this.get(p_id);
    if (!r) {
      this.sql.exec('DELETE FROM links WHERE touched_at < ?', now - 60 * 24 * 60 * MIN);
      if (this.sql.exec('SELECT count(*) AS n FROM links').one().n >= MAX_LINKS) return reply({ error: 'full' }, 429);
      this.sql.exec('INSERT INTO links(id, token_hash) VALUES (?, ?)', p_id, th);
      r = this.get(p_id);
    } else if (r.token_hash !== th) return reply({ error: 'not yours' }, 403);
    const liveUntil = p_answer === 'deny' ? now : p_car == null ? r.live_until : now + 10 * MIN;
    this.sql.exec('UPDATE links SET hello = ?, car = ?, car_at = ?, live_until = ?, request_at = ?, answer = ?, touched_at = ? WHERE id = ?',
      p_hello, p_car ?? r.car, p_car == null ? r.car_at : now, liveUntil,
      p_answer == null ? r.request_at : null, p_answer ?? r.answer, now, p_id);
    return reply({
      watching: r.seen_at != null && r.seen_at > now - 20_000,
      viewer: r.viewer_at != null && r.viewer_at > now - 2 * MIN ? r.viewer : null,
      requested: p_answer == null && r.request_at != null && r.request_at > now - 30 * MIN,
    });
  }

  async car_remove({ p_id, p_token }) {
    if (typeof p_id !== 'string' || typeof p_token !== 'string') return reply({ error: 'bad input' }, 400);
    this.sql.exec('DELETE FROM links WHERE id = ? AND token_hash = ?', p_id, await hash(p_token));
    return reply(null);
  }

  view_link({ p_id }) {
    const r = typeof p_id === 'string' && this.get(p_id);
    if (!r) return reply({ gone: true });
    const now = Date.now();
    this.sql.exec('UPDATE links SET seen_at = ? WHERE id = ?', now, p_id);
    const live = r.live_until != null && r.live_until > now;
    return reply({
      hello: r.hello,
      car: live ? r.car : null,
      age: live && r.car_at != null ? Math.floor((now - r.car_at) / 1000) : null,
      requested: r.request_at != null && r.request_at > now - 30 * MIN,
      answer: r.answer,
    });
  }

  view_here({ p_id, p_viewer = null }) {
    if (typeof p_id !== 'string' || !text(p_viewer, 1000)) return reply({ error: 'bad input' }, 400);
    this.sql.exec('UPDATE links SET viewer = ?, viewer_at = ? WHERE id = ?', p_viewer, p_viewer == null ? null : Date.now(), p_id);
    return reply(null);
  }

  view_request({ p_id }) {
    if (typeof p_id !== 'string') return reply({ error: 'bad input' }, 400);
    this.sql.exec('UPDATE links SET request_at = ?, answer = NULL WHERE id = ?', Date.now(), p_id);
    return reply(null);
  }
}

const CALLS = new Set(['car_put', 'car_remove', 'view_link', 'view_here', 'view_request']);

export default {
  async fetch(request, env) {
    if (request.method === 'OPTIONS') return new Response(null, { headers: CORS });
    const name = new URL(request.url).pathname.replace(/^\/rpc\//, '');
    if (request.method !== 'POST' || !CALLS.has(name)) return reply({ service: 'driveos-live-share' }, request.method === 'GET' ? 200 : 404);
    const raw = await request.text();
    if (raw.length > 24000) return reply({ error: 'too big' }, 413);
    let body;
    try { body = JSON.parse(raw); } catch (e) { return reply({ error: 'bad input' }, 400); }
    if (!body || typeof body !== 'object') return reply({ error: 'bad input' }, 400);
    const relay = env.RELAY.get(env.RELAY.idFromName('relay'));
    // the object runs the named call itself
    return relay.fetch(new Request('https://relay/' + name, { method: 'POST', body: raw }));
  },
};
