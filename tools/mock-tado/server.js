// A stand-in for tado's servers, for trying the app without touching a real home.
//   node tools/mock-tado/server.js [port]
// Then build with  .\build.ps1 -Mock  and run it in the emulator. Request formats are checked
// strictly against the community API description, so wrong requests fail here as well.
// Test controls: /test/window?room=1  /test/quota?limit=1000&remaining=5  /test/fail?match=REGEX&code=500&times=1
//                /test/ignore-activate?on=1  /test/log  /test/state  /test/expire-access
const http = require('http');
const port = Number(process.argv[2] || 8787);
const HOME = 4711;
const names = ['Living room', 'Kitchen', 'Bedroom', 'Office', 'Bathroom', 'Hall', "Emma's room", 'Guest room', 'Utility room', 'Basement'];
const DAYS = { 0: ['MONDAY_TO_SUNDAY'], 1: ['MONDAY_TO_FRIDAY', 'SATURDAY', 'SUNDAY'], 2: ['MONDAY', 'TUESDAY', 'WEDNESDAY', 'THURSDAY', 'FRIDAY', 'SATURDAY', 'SUNDAY'] };
const heat = (c) => c === null ? { type: 'HEATING', power: 'OFF', temperature: null } : { type: 'HEATING', power: 'ON', temperature: { celsius: c, fahrenheit: c * 1.8 + 32 } };
const day = (dayType, ...steps) => steps.map(([start, c], i) => ({ dayType, start, end: steps[i + 1]?.[0] ?? '00:00', geolocationOverride: false, setting: heat(c) }));
const quota = { limit: 1000, remaining: 1000 };
const log = [], fails = [];
let presence = 'HOME', access = 'none', refresh = 'none', n = 0, approved = false, ignoreActivate = false;
const zones = new Map(names.map((name, i) => {
  const w = i % 3, warm = 20 + w / 2;
  return [i + 1, {
    id: i + 1, name, active: i === 4 ? 0 : 1, overlay: null, window: null, detected: false, inside: 18.4 + (i * 7 % 30) / 10,
    owd: { supported: true, enabled: i !== 5, timeoutInSeconds: 900 },
    away: { type: 'HEATING', preheatingLevel: 'OFF', autoAdjust: false, setting: heat(15) },
    blocks: {
      0: { MONDAY_TO_SUNDAY: i === 4 ? day('MONDAY_TO_SUNDAY', ['00:00', 19], ['06:00', 22.5], ['09:00', 20]) : day('MONDAY_TO_SUNDAY', ['00:00', 18]) },
      1: { MONDAY_TO_FRIDAY: day('MONDAY_TO_FRIDAY', ['00:00', 17], ['06:00', warm], ['08:00', 17.5], ['15:30', warm + 0.5], ['22:30', 17]),
           SATURDAY: day('SATURDAY', ['00:00', 17], ['08:00', warm], ['23:00', 17]), SUNDAY: day('SUNDAY', ['00:00', 17], ['08:00', warm], ['22:30', 17]) },
      2: Object.fromEntries(DAYS[2].map(d => [d, day(d, ['00:00', 18])])),
    },
  }];
}));
zones.set(20, { id: 20, name: 'Hot water', hotWater: true });
const min = (t) => Number(t.slice(0, 2)) * 60 + Number(t.slice(3));
function scheduled(z) {
  const now = new Date(), d = DAYS[2][(now.getDay() + 6) % 7], m = now.getHours() * 60 + now.getMinutes();
  const days = z.blocks[z.active];
  const list = days[d] ?? (d.startsWith('S') && days[d === 'SATURDAY' ? 'SATURDAY' : 'SUNDAY']) ?? days.MONDAY_TO_FRIDAY ?? days.MONDAY_TO_SUNDAY;
  const blocks = list || days.MONDAY_TO_FRIDAY || days.MONDAY_TO_SUNDAY;
  const i = blocks.findLastIndex(b => min(b.start) <= m), next = blocks[i + 1];
  const at = new Date(now); at.setHours(0, next ? min(next.start) : 1440, 0, 0);
  return { setting: blocks[i].setting, next: { start: at.toISOString().replace('.000', ''), setting: (next ?? blocks[0]).setting } };
}
function stateOf(z) {
  if (z.hotWater) return { tadoMode: presence, setting: { type: 'HOT_WATER', power: 'ON', temperature: { celsius: 60 } }, overlay: null, link: { state: 'ONLINE' }, activityDataPoints: {}, sensorDataPoints: {} };
  if (z.overlay?.until && z.overlay.until < Date.now()) z.overlay = null;
  if (z.window && z.window < Date.now()) z.window = null;
  const s = scheduled(z), base = presence === 'AWAY' ? z.away.setting : s.setting;
  const setting = z.window ? heat(null) : z.overlay ? z.overlay.setting : base;
  const target = setting.temperature?.celsius ?? 0;
  const out = {
    tadoMode: presence, geolocationOverride: false, preparation: null, setting, overlayType: z.overlay ? 'MANUAL' : null,
    overlay: z.overlay ? overlayOut(z, s) : null,
    openWindow: z.window ? { detectedTime: new Date().toISOString(), durationInSeconds: z.owd.timeoutInSeconds, expiry: new Date(z.window).toISOString(), remainingTimeInSeconds: Math.round((z.window - Date.now()) / 1000) } : null,
    nextScheduleChange: presence === 'AWAY' ? null : s.next, link: { state: z.id === 10 ? 'OFFLINE' : 'ONLINE' },
    activityDataPoints: { heatingPower: { type: 'PERCENTAGE', percentage: target > z.inside ? 40 : 0 } },
    sensorDataPoints: { insideTemperature: { celsius: z.inside, fahrenheit: 0, type: 'TEMPERATURE' }, humidity: { type: 'PERCENTAGE', percentage: 41 + z.id } },
  };
  if (z.detected) out.openWindowDetected = true;
  return out;
}
function overlayOut(z, s) {
  const t = z.overlay.termination, end = z.overlay.until ? new Date(z.overlay.until).toISOString() : t.typeSkillBasedApp === 'TADO_MODE' ? s.next.start : null;
  return { type: 'MANUAL', setting: z.overlay.setting, termination: { type: t.typeSkillBasedApp, typeSkillBasedApp: t.typeSkillBasedApp, durationInSeconds: t.durationInSeconds, expiry: z.overlay.until ? end : undefined, projectedExpiry: end } };
}
class Bad extends Error { constructor(code, text) { super(text); this.code = code; } }
const need = (ok, text) => { if (!ok) throw new Bad(422, text); };
function checkSetting(s) {
  need(s?.type === 'HEATING' && ['ON', 'OFF'].includes(s.power), 'setting needs type HEATING and power');
  if (s.power === 'ON') need(s.temperature?.celsius >= 5 && s.temperature.celsius <= 25, 'temperature out of range');
  return heat(s.power === 'OFF' ? null : s.temperature.celsius);
}
function putOverlay(z, o) {
  const setting = checkSetting(o?.setting), t = o.termination;
  need(['MANUAL', 'TADO_MODE', 'TIMER'].includes(t?.typeSkillBasedApp), 'bad termination');
  if (t.typeSkillBasedApp === 'TIMER') need(t.durationInSeconds > 0, 'timer needs a duration');
  z.overlay = { setting, termination: t, until: t.typeSkillBasedApp === 'TIMER' ? Date.now() + t.durationInSeconds * 1000 : null };
}
function api(method, path, query, body) {
  const route = (m, re) => method === m && path.match(re);
  let r;
  if (route('GET', /^\/me$/)) return { name: 'Test', homes: [{ id: HOME, name: 'Test home' }] };
  if (!path.startsWith(`/homes/${HOME}`)) throw new Bad(403, 'not your home');
  path = path.slice(`/homes/${HOME}`.length);
  if (route('GET', /^$/)) return { id: HOME, name: 'Test home', generation: 'PRE_LINE_X', skills: [] };
  if (route('GET', /^\/state$/)) return { presence, presenceLocked: true };
  if (route('PUT', /^\/presenceLock$/)) { need(['HOME', 'AWAY'].includes(body?.homePresence), 'bad presence'); presence = body.homePresence; return null; }
  if (route('GET', /^\/zones$/)) return [...zones.values()].map(z => z.hotWater ? { id: z.id, name: z.name, type: 'HOT_WATER' } : { id: z.id, name: z.name, type: 'HEATING', deviceTypes: ['VA02'], openWindowDetection: z.owd });
  if (route('GET', /^\/zoneStates$/)) return { zoneStates: Object.fromEntries([...zones.values()].map(z => [z.id, stateOf(z)])) };
  const heating = (id) => { const z = zones.get(Number(id)); if (!z || z.hotWater) throw new Bad(404, 'no such heating zone ' + id); return z; };
  if (route('POST', /^\/overlay$/)) { need(body?.overlays?.length, 'no overlays'); body.overlays.forEach(o => heating(o.room)); body.overlays.forEach(o => putOverlay(heating(o.room), o.overlay)); return null; }
  if (route('DELETE', /^\/overlay$/)) { need(query.get('rooms'), 'rooms missing'); query.get('rooms').split(',').forEach(id => { heating(id).overlay = null; }); return null; }
  if (!(r = path.match(/^\/zones\/(\d+)(\/.*)$/))) throw new Bad(404, 'unknown path');
  const z = heating(r[1]); path = r[2];
  if (route('GET', /^\/state$/)) return stateOf(z);
  if (route('PUT', /^\/overlay$/)) { putOverlay(z, body); return overlayOut(z, scheduled(z)); }
  if (route('PUT', /^\/openWindowDetection$/)) { need(typeof body?.enabled === 'boolean' && body.timeoutInSeconds >= 0 && body.timeoutInSeconds <= 3600, 'bad detection setting'); Object.assign(z.owd, { enabled: body.enabled, timeoutInSeconds: body.timeoutInSeconds }); return null; }
  if (route('POST', /^\/state\/openWindow\/activate$/)) { if (z.detected && !ignoreActivate) z.window = Date.now() + z.owd.timeoutInSeconds * 1000; return null; }
  if (route('DELETE', /^\/state\/openWindow$/)) { z.window = null; z.detected = false; return null; }
  if (route('GET', /^\/schedule\/activeTimetable$/)) return { id: z.active, type: ['ONE_DAY', 'THREE_DAY', 'SEVEN_DAY'][z.active] };
  if (route('PUT', /^\/schedule\/activeTimetable$/)) { need([0, 1, 2].includes(body?.id), 'bad timetable'); z.active = body.id; return { id: z.active }; }
  if (route('GET', /^\/schedule\/awayConfiguration$/)) return z.away;
  if (route('PUT', /^\/schedule\/awayConfiguration$/)) { need(body?.type === 'HEATING', 'type missing'); z.away = { ...body, setting: checkSetting(body.setting) }; return null; }
  if ((r = route('GET', /^\/schedule\/timetables\/([012])\/blocks$/))) return Object.values(z.blocks[r[1]]).flat();
  if ((r = route('PUT', /^\/schedule\/timetables\/([012])\/blocks\/(\w+)$/))) {
    need(DAYS[r[1]].includes(r[2]), 'day type does not fit the timetable');
    need(Array.isArray(body) && body.length, 'no blocks');
    body.forEach((b, i) => {
      need(b.dayType === r[2], 'wrong dayType in block'); need(/^\d\d:\d\d$/.test(b.start) && /^\d\d:\d\d$/.test(b.end), 'bad time');
      need(b.start === (i ? body[i - 1].end : '00:00'), 'blocks must follow each other from 00:00');
      need(i === body.length - 1 ? b.end === '00:00' : min(b.end) > min(b.start), 'bad end time');
      need(min(b.start) % 5 === 0, 'times go in steps of 5 minutes'); checkSetting(b.setting);
    });
    return (z.blocks[r[1]][r[2]] = body);
  }
  throw new Bad(404, 'unknown path');
}
http.createServer((req, res) => {
  let raw = '';
  req.on('data', d => raw += d).on('end', () => {
    const url = new URL(req.url, 'http://x'), q = url.searchParams;
    const send = (code, body, headers = {}) => { res.writeHead(code, { 'Content-Type': typeof body === 'string' ? 'text/html' : 'application/json', ...headers }); res.end(body === null || body === undefined ? '' : typeof body === 'string' ? body : JSON.stringify(body)); };
    const form = new URLSearchParams(raw);
    if (url.pathname === '/oauth2/device_authorize') {
      if (!form.get('client_id') || form.get('scope') !== 'offline_access') return send(400, { error: 'invalid_request' });
      approved = false;
      const page = `http://10.0.2.2:${port}/oauth2/device`;
      return send(200, { device_code: 'dev', user_code: 'TEST42', verification_uri: page, verification_uri_complete: page + '?user_code=TEST42', expires_in: 300, interval: 2 });
    }
    if (url.pathname === '/oauth2/device') { approved = true; return send(200, '<h1>Test login approved</h1><p>Go back to the app.</p>'); }
    if (url.pathname === '/oauth2/token') {
      const ok = () => { access = 'access' + ++n; refresh = 'refresh' + n; send(200, { access_token: access, refresh_token: refresh, expires_in: 599, token_type: 'Bearer', userId: 'u' }); };
      if (form.get('grant_type') === 'refresh_token') return form.get('refresh_token') === refresh ? ok() : send(400, { error: 'invalid_grant' });
      return approved ? ok() : send(400, { error: 'authorization_pending' });
    }
    if (url.pathname.startsWith('/test/')) {
      const z = zones.get(Number(q.get('room')));
      switch (url.pathname.slice(6)) {
        case 'window': z.detected = q.get('open') !== '0'; if (!z.detected) z.window = null; break;
        case 'quota': if (q.has('limit')) quota.limit = Number(q.get('limit')); if (q.has('remaining')) quota.remaining = Number(q.get('remaining')); break;
        case 'fail': fails.push({ re: new RegExp(q.get('match')), code: Number(q.get('code') || 500), times: Number(q.get('times') || 1) }); break;
        case 'ignore-activate': ignoreActivate = q.get('on') !== '0'; break;
        case 'expire-access': access = 'expired'; break;
        case 'log': { const out = log.join('\n') + '\n'; if (q.has('clear')) log.length = 0; return send(200, out); }
        case 'state': return send(200, { presence, zones: [...zones.values()] });
      }
      return send(200, { ok: true });
    }
    const path = url.pathname.replace('/api/v2', ''), headers = () => ({ ratelimit: `"perday";r=${quota.remaining}${quota.remaining ? '' : ';t=4500'}`, 'ratelimit-policy': `"perday";q=${quota.limit};w=86400` });
    let code = 200, body;
    if (req.headers.authorization !== 'Bearer ' + access) { code = 401; body = { errors: [{ code: 'unauthorized' }] }; }
    else if (quota.remaining <= 0) { code = 429; body = null; }
    else {
      quota.remaining--;
      const fail = fails.find(f => f.times > 0 && f.re.test(req.method + ' ' + path));
      if (fail) { fail.times--; code = fail.code; body = { errors: [{ code: 'test' }] }; }
      else try { body = api(req.method, path, q, raw ? JSON.parse(raw) : undefined); if (body === null) code = 204; }
      catch (e) { code = e.code || 500; body = { errors: [{ code: 'error', title: e.message }] }; }
    }
    const line = `${code} ${req.method} ${path}${url.search} ${raw}`; log.push(line); console.log(line, code >= 400 && body ? JSON.stringify(body) : '');
    send(code, body, headers());
  });
}).listen(port, '0.0.0.0', () => console.log('mock tado on port ' + port));
