/* Nocturne interactive demo.
 * An HTML imitation of the Android app's main screens, driven by a simulated BedJet and a demo
 * clock. It is not the app: nothing here talks to Bluetooth, and screens can lag behind the app. */
(() => {
'use strict';

/* ---------------- Constants ---------------- */
const DAY = 1440;
const CLOCK_MIN = 18 * 60, CLOCK_MAX = 36 * 60;          // Monday 18:00 to Tuesday 12:00
const DAYS = ['M', 'T', 'W', 'T', 'F', 'S', 'S'];
const DAY_NAMES = ['Mon', 'Tue', 'Wed', 'Thu', 'Fri', 'Sat', 'Sun'];
const MONTHS = ['Jan', 'Feb', 'Mar', 'Apr', 'May', 'Jun', 'Jul', 'Aug', 'Sep', 'Oct', 'Nov', 'Dec'];
const TODAY = new Date(2026, 11, 4);                         // Monday 9 November 2026

const MODES = {
  turbo: { label: 'Turbo', short: 'Turbo', min: 43, max: 43 },
  heat: { label: 'Heat', short: 'Heat', min: 19, max: 40 },
  ext: { label: 'Long heat', short: 'Long', min: 19, max: 33.5 },
  cool: { label: 'Cool', short: 'Cool', min: 19, max: 31 },
  dry: { label: 'Dry', short: 'Dry', min: 19, max: 31 },
  wait: { label: 'Pause', short: 'Pause' },
  off: { label: 'Off', short: 'Off' },
};
const HEAT_BOUNDS = [30, 34, 38];

const PALETTES = {
  midnight: { name: 'Midnight Ink', ground: '#0B0D18', glow: '#1A1F3A', accent: '#B48CFF', sheet: '#171A2C', menu: '#232740', onPrimary: '#12152A' },
  forest: { name: 'Forest', ground: '#08120E', glow: '#183428', accent: '#7FDCA6', sheet: '#0F1F18', menu: '#1B3027', onPrimary: '#08120E' },
  graphite: { name: 'Graphite', ground: '#000000', glow: '#18191D', accent: '#DCDFE6', sheet: '#111214', menu: '#1F2024', onPrimary: '#000000' },
  plum: { name: 'Plum', ground: '#120A18', glow: '#33204A', accent: '#D6A6FF', sheet: '#1C1324', menu: '#2B1E38', onPrimary: '#120A18' },
  rust: { name: 'Autumn Rust', ground: '#160D09', glow: '#4A2614', accent: '#FFB35C', sheet: '#21140E', menu: '#301F16', onPrimary: '#160D09' },
  storm: { name: 'Winter Storm', ground: '#0A1016', glow: '#1E3346', accent: '#8FD3FF', sheet: '#121B24', menu: '#1D2A37', onPrimary: '#0A1016' },
};
const DARK_INK = { ink: '#F1F3F9', ink2: '#BCC2D4', ink3: '#858CA2', glass: 'rgba(255,255,255,.075)', glass2: 'rgba(255,255,255,.12)', hair: 'rgba(255,255,255,.07)', cool: '#4FB3FF' };
const OVERCAST = { ground: '#CED2D8', glow: '#E2E5E9', accent: '#1F7CC2', primary: '#2F93DC', onPrimary: '#FFFFFF', sheet: '#E6E9ED', menu: '#F2F3F5',
  ink: '#14171D', ink2: '#3B4250', ink3: '#646C7B', glass: 'rgba(255,255,255,.55)', glass2: 'rgba(0,0,0,.08)', hair: 'rgba(0,0,0,.08)', cool: '#2B8EE0' };

const WAKE_BUTTONS = {
  snoozeWarm: 'Snooze warm 10m', snoozeCool: 'Snooze cool 10m', warm30: 'Warm 30m', cool30: 'Cool 30m', off: 'Off',
};

const TRY = [
  ['start', 'Start a night from Tonight'],
  ['timelapse', 'Press ▶ on Demo time and watch the night run to your alarm'],
  ['checkin', 'Answer the morning check-in'],
  ['editstep', 'Open a profile and change a step'],
  ['remote', 'Change the mode on Remote'],
  ['sleep', 'Open a night in Night history'],
  ['palette', 'Pick another palette in Settings → Appearance'],
  ['widget', 'Use a widget on the home screen'],
];

/* ---------------- Helpers ---------------- */
const $ = (sel, root = document) => root.querySelector(sel);
const esc = (s) => String(s).replace(/[&<>"']/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]));
const clamp = (v, a, b) => Math.min(b, Math.max(a, v));
const clone = (o) => JSON.parse(JSON.stringify(o));
const sum = (a, f) => a.reduce((t, x) => t + f(x), 0);
const pad = (n) => String(n).padStart(2, '0');
const tod = (m) => ((Math.round(m) % DAY) + DAY) % DAY;
const hhmm = (m) => { const t = tod(m); return `${pad(Math.floor(t / 60))}:${pad(t % 60)}`; };
const nightAbs = (t) => (t < 12 * 60 ? t + DAY : t);
const round5 = (m) => Math.round(m / 5) * 5;
const ceil5 = (m) => Math.ceil(m / 5) * 5;
function dur(m, long = false) {
  m = Math.round(m);
  const h = Math.floor(m / 60), r = m % 60;
  if (h === 0) return `${r} min`;
  if (r === 0) return `${h} h`;
  return long ? `${h} h ${r} min` : `${h} h ${pad(r)}`;
}
function temp(c, settings = S.settings) {
  if (c == null) return '';
  if (settings.fahrenheit) return `${Math.round(c * 9 / 5 + 32)}°F`;
  return `${Number.isInteger(c) ? c : c.toFixed(1)}°C`;
}
function modeColor(mode, t) {
  if (mode === 'turbo') return 'var(--heat4)';
  if (mode === 'heat' || mode === 'ext') return `var(--heat${1 + HEAT_BOUNDS.filter((b) => b <= t).length})`;
  if (mode === 'cool') return 'var(--cool)';
  if (mode === 'dry') return 'var(--dry)';
  return 'var(--off)';
}
function stepName(s) {
  if (s.mode === 'wait' || s.mode === 'off') return MODES[s.mode].label;
  return `${MODES[s.mode].label} ${temp(s.temp)}`;
}
function rng(seed) {
  return () => { seed |= 0; seed = (seed + 0x6D2B79F5) | 0; let t = Math.imul(seed ^ (seed >>> 15), 1 | seed);
    t = (t + Math.imul(t ^ (t >>> 7), 61 | t)) ^ t; return ((t ^ (t >>> 14)) >>> 0) / 4294967296; };
}
function dateLabel(offsetDays) {
  const d = new Date(2026,11,4); d.setDate(d.getDate() + offsetDays);
  return `${DAY_NAMES[(d.getDay() + 6) % 7]} ${d.getDate()} ${MONTHS[d.getMonth()]}`;
}
const storage = {
  get(k) { try { return JSON.parse(localStorage.getItem(k)); } catch { return null; } },
  set(k, v) { try { localStorage.setItem(k, JSON.stringify(v)); } catch { /* storage blocked */ } },
};

/* ---------------- Profiles and plans ---------------- */
const step = (mode, t, fan, d) => ({ mode, temp: t, fan, dur: d });
const PRESETS = {
  summer: { name: 'Summer Cool', season: 'summer', bed: 22 * 60 + 30, wake: 7 * 60, wakeWithAlarm: true,
    start: [step('cool', 22, 70, 30)], middle: { mode: 'cool', temp: 22, tempTo: 22, fanFrom: 50, fanTo: 25, steps: 3 },
    wakeUp: [step('heat', 30, 30, 20)], after: [step('cool', 22, 40, 20)] },
  winter: { name: 'Winter Warm', season: 'winter', bed: 22 * 60 + 30, wake: 7 * 60, wakeWithAlarm: true,
    start: [step('turbo', 43, 100, 10), step('heat', 35, 50, 30)], middle: { mode: 'ext', temp: 29, tempTo: 27, fanFrom: 30, fanTo: 20, steps: 3 },
    wakeUp: [step('heat', 34, 40, 30)], after: [step('heat', 32, 30, 30)] },
  spring: { name: 'Spring/Autumn', season: 'spring', bed: 22 * 60 + 30, wake: 7 * 60, wakeWithAlarm: true,
    start: [step('heat', 32, 40, 20)], middle: { mode: 'cool', temp: 22, tempTo: 22, fanFrom: 35, fanTo: 20, steps: 3 },
    wakeUp: [step('heat', 32, 35, 25)], after: [] },
  hot: { name: 'Hot Sleeper', season: 'summer', bed: 23 * 60, wake: 7 * 60, wakeWithAlarm: true,
    start: [step('cool', 22, 100, 45)], middle: { mode: 'cool', temp: 22, tempTo: 22, fanFrom: 50, fanTo: 45, steps: 2 },
    wakeUp: [step('cool', 22, 30, 20)], after: [step('cool', 22, 40, 30)] },
  warmcool: { name: 'Warm Start, Cool Night', season: 'any', bed: 22 * 60 + 30, wake: 6 * 60 + 45, wakeWithAlarm: true,
    start: [step('turbo', 43, 100, 10), step('heat', 34, 40, 20)], middle: { mode: 'cool', temp: 22, tempTo: 22, fanFrom: 40, fanTo: 20, steps: 3 },
    wakeUp: [step('heat', 33, 35, 30)], after: [] },
};
function makeProfile(key, id, extra = {}) {
  return Object.assign({ id, fav: false, days: [1, 1, 1, 1, 1, 1, 1], limits: { fanMin: 5, fanMax: 100, tMin: 19, tMax: 43 }, repeatTurbo: false },
    clone(PRESETS[key]), extra);
}

function compile(p, bed, wake, extras = []) {
  const segs = [];
  let t = bed;
  p.start.forEach((s, i) => { segs.push({ ...s, a: t, b: t + s.dur, phase: 'start', i }); t += s.dur; });
  const W = sum(p.wakeUp, (s) => s.dur);
  const ws = Math.max(t, wake - W);
  const m = p.middle, n = Math.max(1, m.steps), len = ws - t;
  if (len > 0) {
    for (let k = 0; k < n; k++) {
      const f = n === 1 ? 0 : k / (n - 1);
      segs.push({ mode: m.mode, temp: Math.round((m.temp + (m.tempTo - m.temp) * f) * 2) / 2,
        fan: Math.round((m.fanFrom + (m.fanTo - m.fanFrom) * f) / 5) * 5,
        a: t + Math.round(len * k / n), b: t + Math.round(len * (k + 1) / n), phase: 'middle', i: k });
    }
  }
  t = ws;
  p.wakeUp.forEach((s, i) => { segs.push({ ...s, a: t, b: t + s.dur, phase: 'wakeUp', i }); t += s.dur; });
  p.after.forEach((s, i) => { segs.push({ ...s, a: t, b: t + s.dur, phase: 'after', i }); t += s.dur; });
  extras.forEach((s) => { segs.push({ ...s, a: t, b: t + s.dur, phase: 'extra', i: 0 }); t += s.dur; });
  return segs;
}
const planEnd = (segs) => (segs.length ? segs[segs.length - 1].b : 0);
const wakeAt = (segs) => { const w = segs.filter((s) => s.phase === 'wakeUp'); return w.length ? w[w.length - 1].b : null; };

/* ---------------- Sleep history ---------------- */
function makeStages(r, bed, wake) {
  const out = []; let t = Math.min(wake, bed + 8 + Math.floor(r() * 18)); let wakes = 0;
  if (t > bed) out.push({ s: 'awake', a: bed, b: t });
  let cycle = 0;
  while (t < wake - 20) {
    const deep = cycle < 2 ? 25 + r() * 25 : 5 + r() * 12;
    const rem = 10 + cycle * 6 + r() * 10;
    const light = 35 + r() * 20;
    for (const [s, d] of [['light', light * .5], ['deep', deep], ['light', light * .5], ['rem', rem]]) {
      const b = Math.min(wake - 5, t + d); if (b > t) out.push({ s, a: t, b }); t = b;
    }
    if (r() < .35 && t < wake - 40) { const b = t + 4 + r() * 8; out.push({ s: 'awake', a: t, b }); t = b; wakes++; }
    cycle++;
  }
  if (wake > t) out.push({ s: 'awake', a: t, b: wake });
  const asleep = sum(out.filter((x) => x.s !== 'awake'), (x) => x.b - x.a);
  return { stages: out, asleep, wakes };
}
function makeHistory() {
  const r = rng(20261109), nights = [];
  const feels = [null, 'right', 'right', 'right', 'hot', 'cold'];
  const prof = makeProfile('summer', 'x');
  for (let k = 1; k <= 91; k++) {
    const bed = 22 * 60 + 25 + Math.floor(r() * 70), wake = DAY + 6 * 60 + 40 + Math.floor(r() * 40);
    const st = makeStages(r, bed, wake);
    nights.push({ id: `n${k}`, date: dateLabel(-k), bed, wake, ...st, feel: feels[Math.floor(r() * feels.length)],
      profile: 'Summer Cool', segs: compile(prof, bed, wake - 20 + 20, []) });
  }
  nights[0].wakes = 1;
  return nights;
}

/* ---------------- State ---------------- */
let S;
function freshState() {
  const profiles = [makeProfile('summer', 'p1', { fav: true }), makeProfile('winter', 'p2'), makeProfile('warmcool', 'p3', { days: [1, 1, 1, 1, 1, 0, 0] })];
  return {
    clock: 22 * 60 + 10, playing: false, speed: 5, lastTick: 0, dragging: false,
    air: 22.5, room: 19.5,
    bedjet: { mode: 'off', temp: 22, fan: 50, endsAt: null, then: null },
    remote: { mode: 'cool', temp: 22, fan: 50, runFor: 60 },
    link: 'ok', outOfRange: false,
    profiles, drafts: {}, tonightProfile: 'p1', tonightWake: null,
    night: null, nights: makeHistory(),
    presets: [
      { id: 'turbo', mode: 'turbo', temp: 43, fan: 100, dur: 10 },
      { id: 'heat', mode: 'heat', temp: 32, fan: 50, dur: 30 },
      { id: 'cool', mode: 'cool', temp: 22, fan: 50, dur: 720 },
      { id: 'dry', mode: 'dry', temp: 28, fan: 50, dur: 30 },
      { id: 'boost' }, { id: 'off' },
    ],
    editPresets: false,
    boost: { heatMin: 5, temp: 32 },
    setup: { bt: true, notif: true, alarms: false, alarmapp: false, battery: false },
    settings: {
      lights: true, beeps: false, slot: 3, theme: 'dark', palette: 'midnight', fahrenheit: false,
      alarmApps: ['samsung', 'google'], alarmFrom: 'samsung', alarm: null, reminder: false,
      autoStart: { on: false, mode: 'fixed', at: 22 * 60 + 30, before: 8 * 60 + 30, charging: true, firedFor: null },
      wakeButtons: ['snoozeWarm', 'warm30', 'off'], quietStatus: false,
      autoBackup: true, hcRead: true,
    },
    backups: [{ when: 'Sun 8 Nov, 03:00', kind: 'Automatic' }, { when: 'Sat 7 Nov, 03:00', kind: 'Automatic' }],
    sleepRange: 7, sleepSel: 0,
    notif: null, toast: null, home: false,
  };
}

/* ---------------- Navigation ----------------
 * A route is { tab, paths: { tab: [page, ...] }, overlay }. Every navigation pushes a browser
 * history entry, so the phone's back arrow and the browser's back/forward both work. */
const NAV = { list: [], i: -1, push: window.parent === window };
let R; NAV.push = window.parent === window;
const ROOT = () => ({ tab: 'tonight', paths: { tonight: [{ p: 'home' }], remote: [{ p: 'home' }], profiles: [{ p: 'home' }], settings: [{ p: 'home' }] }, overlay: null, home: false });
const curPage = () => { const st = R.paths[R.tab]; return st[st.length - 1]; };
function hashOf(r) {
  if (r.home) return '#home';
  const page = r.paths[r.tab][r.paths[r.tab].length - 1];
  return `#${r.tab}${page.p !== 'home' ? '/' + page.p : ''}${r.overlay ? '/' + r.overlay.k : ''}`;
}
function commit(next, anim, replace = false) {
  const prevKey = overlayKey();
  R = next;
  if (replace) NAV.list[NAV.i] = clone(R);
  else { NAV.list = NAV.list.slice(0, NAV.i + 1); NAV.list.push(clone(R)); NAV.i++; }
  if (NAV.push && window.parent === window) {
    try { (replace ? history.replaceState : history.pushState).call(history, { demo: NAV.i }, '', hashOf(R)); } catch { NAV.push = false; }
  }
  render(anim, prevKey !== overlayKey());
}
function nav(fn, anim = 'fwd', replace = false) { const n = clone(R); fn(n); commit(n, anim, replace); }
function push(page) { nav((n) => { n.overlay = null; n.paths[n.tab].push(page); }, 'fwd'); }
function open(overlay) { nav((n) => { n.overlay = overlay; }, null); }
function swapOverlay(overlay) { nav((n) => { n.overlay = overlay; }, null, true); }
function back() {
  if (NAV.i <= 0) {
    // Nothing to go back to in history: close what is open or pop the page directly.
    if (R.overlay) return nav((n) => { n.overlay = null; }, null, true);
    if (R.paths[R.tab].length > 1) return nav((n) => { n.paths[n.tab].pop(); }, 'back', true);
    return;
  }
  if (NAV.push) history.back(); else goIndex(NAV.i - 1);
}
function goIndex(i) {
  const target = NAV.list[i];
  if (!target) return;
  const dir = i < NAV.i ? 'back' : 'fwd';
  const prevKey = overlayKey();
  const prevPage = JSON.stringify([R.tab, curPage(), R.home]);
  NAV.i = i; R = clone(target);
  const pg = curPage();
  if (pg && pg.p === 'editor' && !S.drafts[pg.id]) {
    const saved = S.profiles.find((p) => p.id === pg.id);
    if (saved) S.drafts[pg.id] = { p: clone(saved), dirty: false };
  }
  const samePage = prevPage === JSON.stringify([R.tab, curPage(), R.home]);
  render(samePage ? null : dir, prevKey !== overlayKey());
}
window.addEventListener('popstate', (e) => {
  const i = e.state && typeof e.state.demo === 'number' ? e.state.demo : 0;
  if (!NAV.list[i]) return;
  goIndex(i);
});
const overlayKey = () => (R && R.overlay ? JSON.stringify(R.overlay) : '');

/* ---------------- Toasts, notifications, checklist ---------------- */
let toastTimer, notifTimer;
function toast(msg) {
  S.toast = msg; renderToast();
  clearTimeout(toastTimer); toastTimer = setTimeout(() => { S.toast = null; renderToast(); }, 2600);
}
function notify(n, ms = 9000) {
  S.notif = n; renderNotif();
  clearTimeout(notifTimer); notifTimer = setTimeout(() => { S.notif = null; renderNotif(); }, ms);
}
let tried = new Set(storage.get('nocturne-demo-tried') || []);
function tick(k) {
  if (tried.has(k)) return;
  tried.add(k); storage.set('nocturne-demo-tried', [...tried]); renderTry();
}

/* ---------------- BedJet simulation ---------------- */
let sendEpoch = 0; // Reset bumps this so a send still in flight is dropped.
function send(label, apply, quiet = false) {
  if (S.outOfRange) { toast("Can't reach the BedJet. Nothing was sent."); return false; }
  if(S.link==='sending')return false;
  S.link = 'sending'; render();
  const epoch = sendEpoch;
  setTimeout(() => { if (epoch !== sendEpoch) return; if(S.outOfRange){S.link='ok';render();toast('Connection lost. Outcome unknown.');return;} if(S.refuseNext){S.refuseNext=false;S.link='ok';render();toast('BedJet declined the change.');return;} apply(); S.link = 'ok'; render(); if (!quiet) toast(label); }, 420);
  return true;
}
function runPreset(pr) {
  if (pr.id === 'off') return send('BedJet off', () => { S.bedjet = { ...S.bedjet, mode: 'off', endsAt: null, then: null, queue: null }; stopNight(); });
  if (pr.id === 'boost') {
    return send(`Boost: Turbo, then Heat for ${S.boost.heatMin} min`, () => {
      stopNight();Object.assign(S.remote,{mode:'turbo',temp:43,fan:100,runFor:10});
      S.bedjet = { mode: 'turbo', temp: 43, fan: 100, endsAt: S.clock + 10, then: S.boost.heatMin ? { mode: 'heat', temp: S.boost.temp, fan: 50, dur: S.boost.heatMin } : null };
    });
  }
  return send(`${stepName(pr)} for ${dur(pr.dur)}`, () => {
    stopNight();
    S.bedjet = { mode: pr.mode, temp: pr.temp, fan: pr.fan, endsAt: S.clock + Math.min(pr.dur,maxDuration(pr.mode,pr.temp,pr.fan)), then: null };Object.assign(S.remote,{mode:pr.mode,temp:pr.temp,fan:pr.fan,runFor:S.bedjet.endsAt-S.clock});
  });
}
function segAt(segs, t) { return segs.find((s) => t >= s.a && t < s.b) || null; }
function nightSegs() {
  const n = S.night; if (!n) return [];
  let segs = compile(n.profile, n.bed, n.wake, n.extras);
  const z = n.snooze;
  if (z) {
    // A snooze runs its own step over whatever the plan had for those minutes.
    segs = segs.flatMap((s) => {
      if (s.b <= z.a || s.a >= z.b) return [s];
      const out = [];
      if (s.a < z.a) out.push({ ...s, b: z.a });
      if (s.b > z.b) out.push({ ...s, a: z.b });
      return out;
    });
    segs.push({ ...z, phase: 'snooze', i: 0 });
    segs.sort((x, y) => x.a - y.a);
  }
  return segs;
}

function simulateMinute() {
  const bj = S.bedjet;
  if (S.night && S.outOfRange) return;
  if (S.night) {
    const segs = nightSegs();
    const s = segAt(segs, S.clock);
    if (s) Object.assign(bj, { mode: s.mode === 'wait' ? 'off' : s.mode, temp: s.temp ?? bj.temp, fan: s.fan ?? bj.fan, endsAt: s.b, then: null });
    const ws = segs.find((x) => x.phase === 'wakeUp');
    if (ws && !S.night.notified && S.clock >= ws.a) { S.night.notified = true; wakeNotification(); }
    if (S.clock >= planEnd(segs)) finishNight();
  } else if (bj.endsAt != null && S.clock >= bj.endsAt) {
    if (bj.queue && bj.queue.length) { const [nx, ...more] = bj.queue; S.bedjet = { ...nx, then: null, queue: more }; }
    else if (bj.then) { const t = bj.then; S.bedjet = { mode: t.mode, temp: t.temp, fan: t.fan, endsAt: S.clock + t.dur, then: null }; }
    else S.bedjet = { ...bj, mode: 'off', endsAt: null, queue: null };
  }
  // Air from the BedJet drifts toward what it is doing.
  const m = S.bedjet.mode;
  const target = m === 'off' ? S.room + 1.5 : m === 'turbo' ? 41 : m === 'cool' ? Math.max(S.room + .5, S.bedjet.temp) : m === 'dry' ? S.room + 3 : S.bedjet.temp;
  S.air += (target - S.air) * .18;
  // Auto-start and bedtime reminder.
  const a = S.settings.autoStart;
  if (a.on && !S.night && a.firedFor !== 'mon') {
    const startAt = a.mode === 'fixed' ? nightAbs(a.at) : (wakeFor(tonightProfile()).at - a.before);
    if (S.clock >= startAt && S.clock < startAt + 30) { a.firedFor = 'mon'; startNight(true); }
  }
  if (S.settings.reminder && !S.night && !S.reminded) {
    const bed = nightAbs(tonightProfile().bed);
    if (S.clock >= bed - 30 && S.clock < bed) {
      S.reminded = true;
      notify({ title: `Bedtime at ${hhmm(bed)}`, text: `${tonightProfile().name} is ready for tonight.`, acts: [{ l: 'Start night now', a: 'startNight' }] });
    }
  }
}
function wakeNotification() {
  const segs = nightSegs(); const w = segs.filter((s) => s.phase === 'wakeUp');
  if (!w.length) return;
  notify({
    title: `Waking you at ${hhmm(w[w.length - 1].b)}`,
    text: `${stepName(w[0])} · fan ${w[0].fan}% until your alarm`,
    acts: S.settings.wakeButtons.map((k) => ({ l: WAKE_BUTTONS[k], a: 'wakeAct', v: k })),
  }, 12000);
}

/* ---------------- Night lifecycle ---------------- */
const ALARM_APPS = {
  samsung: { name: 'Samsung Clock', clock: true, icon: '#1E6FD9' },
  google: { name: 'Google Clock', clock: true, icon: '#34A853' },
  whitenoise: { name: 'White Noise', clock: false, icon: '#7C5CD6', hint: 'Has set an alarm on this phone' },
};
const alarmCounts = () => S.settings.alarm != null && S.settings.alarmApps.includes(S.settings.alarmFrom);
const tonightProfile = () => S.profiles.find((p) => p.id === S.tonightProfile) || S.profiles[0];
function wakeFor(p) {
  if (S.tonightWake != null) return { at: nightAbs(S.tonightWake), src: 'Tonight only' };
  if (p.wakeWithAlarm && alarmCounts())
    return { at: nightAbs(S.settings.alarm), src: `${ALARM_APPS[S.settings.alarmFrom].name} alarm` };
  return { at: nightAbs(p.wake), src: S.night ? "Profile's wake time" : 'Profile fallback' };
}
function startNight(auto = false) {
  const p = tonightProfile();
  const go = () => {
    const w = wakeFor(p);
    S.night = { profile: clone(p), bed: Math.round(S.clock), wake: w.at, src: w.src === 'Profile fallback' ? "Profile's wake time" : w.src, extras: [], notified: false, startAir: S.air,events:[[dayTime(S.clock),'Night started'],[dayTime(S.clock),'Wake set for '+dayTime(w.at)]] };
    S.morning=false;simulateMinute();
    tick('start');
  };
  if (S.night||S.link==='sending')return;
  if (S.outOfRange) { toast("Can't reach the BedJet. Nothing was sent."); return; }
  if (auto) { go(); toast('Auto-start: tonight is on the BedJet'); return; }
  send(auto ? 'Auto-start: tonight is on the BedJet' : `Tonight is on the BedJet in slot ${S.settings.slot}`, go);

}
function rewriteNight(msg) {
  if (!S.night) return;
  const w = wakeFor(S.night.profile);
  send(msg, () => { if (!S.night) return; S.night.wake = w.at; S.night.src = w.src; (S.night.events??=[]).push([dayTime(S.clock),'Wake '+dayTime(w.at)+' confirmed']); simulateMinute(); });
}
function stopNight() { if (S.night) { S.night = null; } }
function finishNight(early = false) {
  const n = S.night; if (!n) return;
  const segs = nightSegs();
  const wake = Math.max(n.bed, early ? S.clock : (wakeAt(segs) ?? n.wake));
  const r = rng(Math.round(n.bed * 7 + wake));
  const st = makeStages(r, n.bed, wake);
  S.nights.unshift({ id: `n${Date.now()}`, date: dateLabel(S.clock>=DAY?1:0), bed: n.bed, wake, ...st, feel: null, profile: n.profile.name, segs, fresh: true, reviewEnd:early?'Night ended early':'Standby observed',events:[...(n.events||[]),[dayTime(S.clock),early?'Programme ended early':'Standby observed']] });
  S.sleepSel = 0;
  S.morning = true;
  S.night = null;
  S.bedjet = { ...S.bedjet, mode: 'off', endsAt: null, then: null, queue: null };
  S.playing = false;
  S.notif = null; renderNotif();
  tick('timelapse');
  if (R.home) nav((x) => { x.home = false; }, 'fade');
  nav((x) => { x.tab = 'tonight'; x.paths.tonight=[{p:'home'}]; x.overlay = { k: 'checkin' }; }, null);
}

/* ---------------- Rendering: shared bits ---------------- */
function planBar(segs, opts = {}) {
  if (!segs.length) return '';
  const a0 = segs[0].a, total = planEnd(segs) - a0;
  const parts = segs.map((s) => `<div class="seg-b" title="${esc(stepName(s))} ${hhmm(s.a)}–${hhmm(s.b)}" style="flex:${s.b - s.a} 1 0;background:${modeColor(s.mode, s.temp)}"></div>`).join('');
  const now = opts.now != null && opts.now >= a0 && opts.now <= a0 + total
    ? `<div class="now" style="left:calc(${((opts.now - a0) / total) * 100}% - 1.5px)" aria-label="Now"></div>` : '';
  let labels = '';
  if (opts.labels) {
    const pct = (t) => clamp(((t - a0) / total) * 100, 0, 100);
    const merged = [];
    opts.labels.forEach(([t, k, v]) => {
      const prev = merged[merged.length - 1];
      if (prev && pct(t) - pct(prev[0]) < 22 && merged.length > 1) { prev[0] = t; prev[1] = `${prev[1]} · ${k}`; prev[2] = `${prev[2]} · ${v}`; }
      else if (prev && pct(t) - pct(prev[0]) < 22) merged.push([t, k, v]);
      else merged.push([t, k, v]);
    });
    labels = `<div class="plan-labels">${merged.map(([t, k, v], i) => {
      const p = pct(t), al = i === 0 ? 'left:0' : p > 75 ? `right:${100 - p}%;text-align:right` : `left:${p}%;transform:translateX(-50%);text-align:center`;
      return `<span style="${al}"><b>${esc(k)}</b>${esc(v)}</span>`; }).join('')}</div>`;
  }
  return `<div class="planbar${opts.thin ? ' thin' : ''}" role="img" aria-label="Night plan">${parts}${now}</div>${labels}`;
}
function legend(segs) {
  const seen = new Map();
  segs.forEach((s) => { const k = stepName(s); if (!seen.has(k)) seen.set(k, modeColor(s.mode, s.temp)); });
  return `<div class="legend">${[...seen].slice(0, 6).map(([k, c]) => `<span><i style="background:${c}"></i>${esc(k)}</span>`).join('')}</div>`;
}
const ICON = {
  moon: '<path d="M20 14.5A8 8 0 0 1 9.5 4a8 8 0 1 0 10.5 10.5z"/>',
  remote: '<path d="M5 4v16M12 4v16M19 4v16"/><circle cx="5" cy="9" r="2.2"/><circle cx="12" cy="15" r="2.2"/><circle cx="19" cy="7" r="2.2"/>',
  list: '<rect x="4" y="4" width="16" height="6" rx="2"/><rect x="4" y="14" width="16" height="6" rx="2"/>',
  gear: '<circle cx="12" cy="12" r="3.2"/><path d="M12 2.5v3M12 18.5v3M2.5 12h3M18.5 12h3M5.3 5.3l2.1 2.1M16.6 16.6l2.1 2.1M5.3 18.7l2.1-2.1M16.6 7.4l2.1-2.1"/>',
  bt: '<path d="M7 7l10 10-5 4V3l5 4L7 17"/>',
  bell: '<path d="M6 16V11a6 6 0 0 1 12 0v5l2 2H4z"/><path d="M10 20a2 2 0 0 0 4 0"/>',
  palette: '<circle cx="12" cy="12" r="9"/><circle cx="8" cy="10" r="1.3"/><circle cx="12" cy="7.5" r="1.3"/><circle cx="16" cy="10" r="1.3"/>',
  shield: '<path d="M12 3l8 3v6c0 4.5-3.4 8-8 9-4.6-1-8-4.5-8-9V6z"/>',
  box: '<path d="M4 7l8-4 8 4v10l-8 4-8-4z"/><path d="M4 7l8 4 8-4M12 11v10"/>',
  sleep: '<path d="M4 18h16M4 18V8M20 18v-5a3 3 0 0 0-3-3h-7v8"/><circle cx="7" cy="12" r="1.6"/>',
  heart: '<path d="M12 20s-7-4.4-7-10a4 4 0 0 1 7-2.6A4 4 0 0 1 19 10c0 5.6-7 10-7 10z"/>',
  info: '<circle cx="12" cy="12" r="9"/><path d="M12 11v6M12 7.5v.5"/>',
  clock: '<circle cx="12" cy="12" r="9"/><path d="M12 7v5l3 2"/>',
};
const svg = (k) => `<svg viewBox="0 0 24 24" aria-hidden="true">${ICON[k]}</svg>`;
const sw = (on, a, v = '', label = '') => `<button class="switch${on ? ' on' : ''}" role="switch" aria-checked="${on}" aria-label="${esc(label)}" data-a="${a}" data-v="${esc(v)}"></button>`;
function slider(key, label, val, min, max, stepv, fmt, opts = {}) {
  const pct = ((val - min) / (max - min)) * 100;
  return `<div class="slider-wrap" data-fmt="${fmt}">
    <div class="slider-head"><span class="small muted">${esc(label)}</span><span class="v">${FMT[fmt](val)}</span></div>
    <input class="slider" type="range" aria-label="${esc(label)}" aria-valuetext="${esc(FMT[fmt](val))}" data-in="${key}" min="${min}" max="${max}" step="${stepv}" value="${val}" style="--pct:${pct}%;${opts.fill ? `--fill:${opts.fill}` : ''}" ${opts.disabled ? 'disabled' : ''}>
    ${opts.ends ? `<div class="slider-ends"><span>${opts.ends[0]}</span><span>${opts.ends[1]}</span></div>` : ''}
  </div>`;
}
const FMT = {
  temp: (v) => temp(Number(v)), fan: (v) => `${v}%`, min: (v) => (Number(v) === 0 ? 'None' : dur(Number(v))), time: (v) => hhmm(Number(v)), plain: (v) => String(v),
};
const topbar = (backLabel, right = '') => `<div class="topbar"><button class="back" data-a="back">‹ ${esc(backLabel)}</button>${right}</div>`;

/* ---------------- Pages ---------------- */
const PAGES = {};

PAGES.tonight_home = () => (S.night ? nightView() : tonightIdle());

function tonightIdle() {
  const p = tonightProfile();
  const w = wakeFor(p);
  const bed = Math.max(nightAbs(p.bed), ceil5(S.clock));
  const segs = compile(p, bed, w.at);
  const bj = S.bedjet;
  const state = S.link === 'sending' ? 'Sending to the BedJet…' : bj.mode === 'off' ? 'Idle' : `${stepName(bj)} · fan ${bj.fan}%${bj.endsAt ? ` · until ${hhmm(bj.endsAt)}` : ''}`;
  const alarmLine = !S.settings.alarmApps.length
    ? `Alarm app not chosen — profile wake ${hhmm(p.wake)}`
    : S.settings.alarm == null ? `No alarm set — profile wake ${hhmm(p.wake)}`
    : !alarmCounts() ? `Alarm ${hhmm(S.settings.alarm)} ignored: from ${ALARM_APPS[S.settings.alarmFrom].name}, not one of your alarm apps — choose in Settings`
    : `Next alarm ${hhmm(S.settings.alarm)} · ${ALARM_APPS[S.settings.alarmFrom].name}`;
  const setupLeft = Object.entries(S.setup).filter(([, v]) => !v);
  const last = S.nights[0];
  const week = S.nights.slice(0, 7);
  return `
  <div class="hero">
    <div class="kicker">Air from the BedJet</div>
    <div class="row between"><div class="big-temp">${temp(Math.round(S.air * 2) / 2)}</div>
      <span class="state"><span class="dot${bj.mode !== 'off' ? ' live' : ''}"></span>${esc(state)}</span></div>
  </div>
  <div class="card" style="margin-top:14px">
    <div class="row between"><span class="kicker">Tonight · ${esc(p.name)}</span><button class="btn ghost" data-a="openOverlay" data-v="pickProfile">Change</button></div>
    <div style="margin-top:8px">${planBar(segs, { labels: [[segs.length ? segs[0].a : bed, 'Bed', hhmm(bed)], (() => { const mm = segs.filter((s) => s.phase === 'middle'); return mm.length ? [(mm[0].a + mm[mm.length - 1].b) / 2, stepName(mm[0]), 'through the night'] : [segs.length ? segs[0].a : bed, '', '']; })(), [wakeAt(segs) ?? w.at, 'Wake', hhmm(w.at)]] })}</div>
    <div class="small faint" style="margin-top:2px">${esc(w.src)} · ${esc(alarmLine)}</div>
    <button class="btn primary block" style="margin-top:14px" data-a="startNight">Start night now</button>
    <button class="btn tonal block" style="margin-top:8px" data-a="openOverlay" data-v="wake">${S.tonightWake != null ? `Tonight-only wake ${hhmm(S.tonightWake)} · change` : 'Set tonight-only wake'}</button>
  </div>
  <div class="h-sec">Quick presets <button data-a="toggleEditPresets">${S.editPresets ? 'Done' : 'Edit'}</button></div>
  ${S.editPresets ? '<p class="small faint" style="margin:-4px 2px 8px">Tap a preset to change it.</p>' : ''}
  <div class="tiles">${S.presets.map(presetTile).join('')}</div>
  ${setupLeft.length ? `<div class="h-sec">Finish setting up <span class="faint" style="letter-spacing:0;text-transform:none">${5 - setupLeft.length} of 5 done</span></div>
  <div class="card tight">${setupLeft.map(([k]) => setupRow(k)).join('')}</div>` : ''}
  <div class="h-sec">Last night</div>
  <button class="card" style="display:block;width:100%" data-a="openSleep" data-v="0">
    <div class="row between"><span class="kicker">${esc(last.date)}</span>${feelPill(last.feel)}</div>
    <div style="font-weight:700;font-size:18px;margin:6px 0 8px">${dur(last.asleep, true)} asleep · woke ${last.wakes} time${last.wakes === 1 ? '' : 's'}</div>
    ${stageBar(last)}
    <div class="row between small" style="margin-top:10px"><span class="faint">This week average ${dur(sum(week, (n) => n.asleep) / week.length, true)}</span><span class="link">Night history ›</span></div>
  </button>`;
}
function presetTile(pr) {
  const sub = { turbo: `${dur(pr.dur)}`, boost: `Turbo + Heat ${S.boost.heatMin}m`, off: 'Stop the BedJet' }[pr.id] ?? `${temp(pr.temp)} · ${dur(pr.dur)}`;
  const name = { boost: 'Boost', off: 'Off' }[pr.id] ?? MODES[pr.mode].label;
  const c = pr.id === 'boost' ? 'var(--heat3)' : pr.id === 'off' ? 'var(--off)' : modeColor(pr.mode, pr.temp);
  const on = !S.night && ((pr.id === 'off' && S.bedjet.mode === 'off') || (pr.mode && S.bedjet.mode === pr.mode && S.bedjet.temp === pr.temp));
  return `<button class="tile${on ? ' on' : ''}" style="--c:${c}" data-a="preset" data-v="${pr.id}">
    ${S.editPresets ? '<span class="badge pill">Edit</span>' : ''}<div class="t">${name}</div><div class="s">${esc(sub)}</div></button>`;
}
function setupRow(k) {
  const t = { bt: ['Bluetooth', 'Find and talk to your BedJet'], notif: ['Notifications', 'Night status and wake-up buttons'], alarms: ['Alarms and reminders', 'Start and change the night on time'],
    alarmapp: ['Your alarm app', 'Samsung Clock or Google Clock'], battery: ['Battery use', 'Set to Unrestricted so overnight changes arrive'] }[k];
  return `<button class="setup-item" data-a="setup" data-v="${k}"><span class="n">!</span><span class="grow"><b>${t[0]}</b><br><span class="small faint">${t[1]}</span></span><span class="link small">Allow</span></button>`;
}
function feelPill(f) {
  if (!f) return '';
  return { right: '<span class="pill good">Just right</span>', hot: '<span class="pill bad">Too hot</span>', cold: '<span class="pill" style="color:var(--cool2)">Too cold</span>' }[f];
}
function stageBar(n) {
  const total = Math.max(1, n.wake - n.bed);
  return `<div class="stagebar" role="img" aria-label="Sleep stages">${n.stages.map((s) => `<i class="stage-${s.s}" style="flex:${(s.b - s.a) / total} 1 0"></i>`).join('')}</div>`;
}

function nightView() {
  const n = S.night, segs = nightSegs();
  if (!segs.length) return `<div class="night-hero"><span class="state small muted">Night running · ${esc(n.profile.name)}</span><div class="step">Nothing planned</div><div class="muted">This profile has no steps, so the BedJet stays off.</div></div>
  <div class="btn-row"><button class="btn danger" data-a="openOverlay" data-v="endNight">End night</button></div>`;
  const cur = segAt(segs, S.clock) || segs[0];
  const idx = segs.indexOf(cur);
  const next = segs[idx + 1];
  const wake = wakeAt(segs) ?? n.wake, end = planEnd(segs);
  const leftToWake = wake - S.clock;
  const phaseName = { start: 'Start', middle: 'Through the night', wakeUp: 'Wake-up', after: 'After waking', extra: 'Extra time', snooze: 'Snooze' }[cur.phase];
  return `
  <div class="night-hero">
    <span class="state small muted" style="display:inline-flex;gap:8px;align-items:center"><span class="dot live"></span>Night running · ${esc(n.profile.name)}</span>
    <div class="step">${esc(stepName(cur))}</div>
    <div class="muted">Fan ${cur.fan}% · step ${idx + 1} of ${segs.length} · ${phaseName}</div>
  </div>
  <div class="card" style="margin-top:14px">
    ${planBar(segs, { now: S.clock, labels: [[segs[0].a, 'Bed', hhmm(n.bed)], [wake, 'Wake', hhmm(wake)], [end, 'Off', hhmm(end)]] })}
    <div class="small muted" style="margin-top:4px">${next ? `Next: ${esc(stepName(next))} at ${hhmm(next.a)}` : `BedJet turns off at ${hhmm(end)}`}</div>
    ${legend(segs)}
  </div>
  <div class="ring-row">
    <div class="stat"><div class="k">Air</div><div class="v">${temp(Math.round(S.air * 2) / 2)}</div></div>
    <div class="stat"><div class="k">Wake</div><div class="v">${hhmm(wake)}</div></div>
    <div class="stat"><div class="k">${leftToWake > 0 ? 'Until wake' : 'Woke'}</div><div class="v">${leftToWake > 0 ? dur(leftToWake) : hhmm(wake)}</div></div>
  </div>
  <div class="small faint" style="margin:2px 2px 0">${esc(n.src)}${n.extras.length ? ` · plus ${dur(sum(n.extras, (e) => e.dur))} extra` : ''}</div>
  <div class="btn-row"><button class="btn tonal" data-a="openOverlay" data-v="wake">Change wake</button><button class="btn danger" data-a="openOverlay" data-v="endNight">End night</button></div>
  <button class="btn ghost block" style="margin-top:6px" data-a="menu" data-v="nightMore">More</button>
  <div class="card tight" style="margin-top:12px">
    <div class="kicker">Tonight on the BedJet</div>
    ${segs.map((s, i) => `<div class="row small" style="padding:7px 0;border-bottom:1px solid var(--hair);${i === idx ? 'font-weight:700' : 'color:var(--ink2)'}">
      <i style="width:10px;height:10px;border-radius:3px;background:${modeColor(s.mode, s.temp)}"></i>
      <span style="width:92px">${hhmm(s.a)}–${hhmm(s.b)}</span><span class="grow">${esc(stepName(s))}${s.fan != null && s.mode !== 'wait' ? ` · fan ${s.fan}%` : ''}</span>${i === idx ? '<span class="pill accent">Now</span>' : ''}</div>`).join('')}
    <p class="tiny faint" style="margin:10px 0 0">The BedJet runs this on its own from programme slot ${S.settings.slot}. Your phone can sleep.</p>
  </div>`;
}

PAGES.sleep = () => {
  const rng7 = S.sleepRange;
  const list = S.nights.slice(0, rng7 === 90 ? 91 : rng7);
  let bars;
  if (rng7 === 90) {
    bars = []; for (let w = 0; w < 13; w++) { const wk = S.nights.slice(w * 7, w * 7 + 7); bars.push({ v: sum(wk, (n) => n.asleep) / wk.length, d: `${w === 0 ? 'Now' : `-${w}w`}`, i: w * 7 }); }
  } else bars = list.map((n, i) => ({ v: n.asleep, d: rng7 === 7 ? n.date.slice(0, 2) : (i % 5 === 0 ? n.date.split(' ')[1] : ''), i }));
  bars.reverse();
  const avg = sum(list, (n) => n.asleep) / list.length;
  const sel = S.nights[S.sleepSel] || S.nights[0];
  const h = (v) => clamp((v - 240) / (560 - 240), .06, 1) * 100;
  return `${topbar(R.tab === 'settings' ? 'Settings' : 'Tonight')}
  <h1 class="h-page">Night history</h1>
  <div class="seg" role="tablist">${[[7, '7 days'], [30, '30 days'], [90, '3 months']].map(([v, l]) => `<button class="${rng7 === v ? 'on' : ''}" data-a="sleepRange" data-v="${v}">${l}</button>`).join('')}</div>
  <div class="card" style="margin-top:12px">
    <div class="kicker">Average asleep</div><div style="font:700 28px Bricolage,Figtree;margin-top:4px">${dur(avg, true)}</div>
    <div class="bars" style="gap:${rng7 === 30 ? 2 : 6}px">${bars.map((b) => `<button class="${S.sleepSel === b.i || (rng7 === 90 && S.sleepSel >= b.i && S.sleepSel < b.i + 7) ? 'on' : ''}" data-a="sleepSel" data-v="${b.i}" aria-label="${dur(b.v, true)}"><div class="b" style="height:${h(b.v)}%"></div><span class="d">${b.d}</span></button>`).join('')}</div>
  </div>
  ${sleepDay(sel)}
  <div class="h-sec">Nights</div>
  <div class="list">${list.slice(0, 14).map((n, i) => `<button class="listrow" data-a="sleepSel" data-v="${i}">
    <span class="grow"><span class="t">${esc(n.date)}</span><br><span class="s">${dur(n.asleep, true)} asleep · ${hhmm(n.bed)} → ${hhmm(n.wake)}</span></span>${feelPill(n.feel) || (n.wakes > 2 ? '<span class="pill warn">1 issue</span>' : '')}</button>`).join('')}</div>`;
};
function sleepDay(n) {
  const total = Math.max(1, n.wake - n.bed);
  const lane = (k) => n.stages.filter((s) => s.s === k).map((s) => `<i class="stage-${k}" style="left:${((s.a - n.bed) / total) * 100}%;width:${((s.b - s.a) / total) * 100}%"></i>`).join('');
  const bj = n.segs.filter((s) => s.a < n.wake).map((s) => `<i style="left:${clamp((s.a - n.bed) / total, 0, 1) * 100}%;width:${clamp((Math.min(s.b, n.wake) - Math.max(s.a, n.bed)) / total, 0, 1) * 100}%;background:${modeColor(s.mode, s.temp)}"></i>`).join('');
  const st = (k) => sum(n.stages.filter((s) => s.s === k), (s) => s.b - s.a);
  const week = S.nights.slice(1, 8); const avg = sum(week, (x) => x.asleep) / week.length;
  const diff = Math.round(n.asleep - avg);
  return `<div class="card">
    <div class="row between"><div><div class="kicker">${esc(n.date)}${n.fresh ? ' · just now' : ''}</div><div style="font-weight:700;font-size:18px;margin-top:4px">${dur(n.asleep, true)} asleep</div></div>${feelPill(n.feel)}</div>
    <div class="small faint" style="margin:2px 0 12px">${hhmm(n.bed)} → ${hhmm(n.wake)} · ${esc(n.profile)}</div>
    ${S.settings.hcRead ? `<div class="lanes">
      <span>Awake</span><div class="lane">${lane('awake')}</div>
      <span>REM</span><div class="lane">${lane('rem')}</div>
      <span>Light</span><div class="lane">${lane('light')}</div>
      <span>Deep</span><div class="lane">${lane('deep')}</div>
      <span>BedJet</span><div class="lane">${bj}</div>
    </div>
    <div class="slider-ends" style="margin:6px 0 0 60px"><span>${hhmm(n.bed)}</span><span>${hhmm(n.bed + total / 2)}</span><span>${hhmm(n.wake)}</span></div>`
    : `<div class="lanes"><span>BedJet</span><div class="lane">${bj}</div></div><p class="small faint">Turn on Health Connect in Settings to see sleep stages next to the BedJet.</p>`}
    <div class="figs" style="margin-top:12px">
      <div class="stat"><div class="k">In bed</div><div class="v">${dur(total)}</div></div>
      <div class="stat"><div class="k">Woke</div><div class="v">${n.wakes} time${n.wakes === 1 ? '' : 's'}</div></div>
      ${S.settings.hcRead ? `<div class="stat"><div class="k">Deep</div><div class="v">${dur(st('deep'))}</div></div><div class="stat"><div class="k">REM</div><div class="v">${dur(st('rem'))}</div></div>` : ''}
    </div>
    <p class="small muted" style="margin:10px 0 0">${diff >= 0 ? `${dur(diff)} more` : `${dur(-diff)} less`} than your 7-night average of ${dur(avg, true)}.</p>
  </div>`;
}

PAGES.remote_home = () => {
  const bj = S.bedjet, rm = S.remote, on = bj.mode !== 'off';
  const md = MODES[rm.mode];
  const line = S.link === 'sending' ? 'Sending…' : on
    ? `Target ${temp(bj.temp)} · fan ${bj.fan}%${bj.endsAt ? ` · ${dur(Math.max(0, bj.endsAt - S.clock))} left, until ${hhmm(bj.endsAt)}` : ''}` : 'The BedJet is off.';
  return `<h1 class="h-page">Remote</h1>
  <div class="card">
    <div class="row between"><span class="kicker">BedJet now</span><span class="pill${on ? ' accent' : ''}">${MODES[bj.mode].label}</span></div>
    <div class="row" style="gap:24px;margin-top:8px">
      <div><div class="small faint">Air</div><div style="font:700 30px Bricolage,Figtree">${temp(Math.round(S.air * 2) / 2)}</div></div>
      <div><div class="small faint">Room</div><div style="font:700 30px Bricolage,Figtree">${temp(S.room)}</div></div>
    </div>
    <div class="small muted" style="margin-top:6px">${esc(line)}</div>
    ${S.night ? '<p class="tiny faint" style="margin:8px 0 0">A night is running. Changing the BedJet here stops the night plan.</p>' : ''}
  </div>
  <div class="h-sec">Mode</div>
  <div class="modes">${['turbo', 'heat', 'ext', 'cool', 'dry', 'off'].map((m) => {
    const c = m === 'off' ? 'var(--off)' : modeColor(m, m === 'heat' ? 34 : m === 'ext' ? 30 : 22);
    const sub = m === 'off' ? 'Stop' : m === 'turbo' ? '43°C · 10 min' : `max ${temp(MODES[m].max)}`;
    return `<button class="mode${bj.mode === m && (m !== 'off' || !on) ? ' on' : ''}" style="--c:${c}" data-a="remoteMode" data-v="${m}"><div class="t">${MODES[m].label}</div><div class="s">${sub}</div></button>`; }).join('')}</div>
  <div class="card" style="margin-top:12px">
    ${slider('remoteTemp', 'Temperature', rm.mode === 'turbo' ? 43 : clamp(rm.temp, md.min || 19, md.max || 31), md.min && md.min !== 43 ? md.min : 19, md.max && md.max !== 43 ? md.max : 31, .5, 'temp', { disabled: rm.mode === 'turbo', ends: [temp(md.min && md.min !== 43 ? md.min : 19), temp(md.max && md.max !== 43 ? md.max : 31)], fill: modeColor(rm.mode, rm.temp) })}
    <div class="divider"></div>
    ${slider('remoteFan', 'Fan', rm.fan, 5, 100, 5, 'fan', { ends: ['5%', '100%'] })}
    <p class="tiny faint" style="margin:4px 0 0">The lowest running fan speed is 5%.</p>
  </div>
  <div class="h-sec">Run for</div>
  <div class="chips">${[[15, '15 min'], [30, '30 min'], [60, '1 h'], [120, '2 h'], [240, '4 h'], [480, '8 h'], [720, 'Max (12 h)']].map(([v, l]) => `<button class="chip${rm.runFor === v ? ' on' : ''}" data-a="runFor" data-v="${v}" ${rm.mode === 'turbo' && v > 10 ? 'disabled style="opacity:.4"' : ''}>${l}</button>`).join('')}
    <button class="chip${![15, 30, 60, 120, 240, 480, 720].includes(rm.runFor) ? ' on' : ''}" data-a="openOverlay" data-v="customRun" ${rm.mode === 'turbo' ? 'disabled style="opacity:.4"' : ''}>${![15, 30, 60, 120, 240, 480, 720].includes(rm.runFor) ? dur(rm.runFor) : 'Custom…'}</button></div>
  <button class="tile big" style="--c:var(--heat3);width:100%;margin-top:16px" data-a="preset" data-v="boost"><div class="t">Boost</div><div class="s">Turbo for 10 min, then Heat for ${S.boost.heatMin} min</div></button>`;
};

PAGES.profiles_home = () => `
  <div class="row between" style="margin-top:8px"><h1 class="h-page" style="margin:0">Profiles</h1>
    <div class="row" style="gap:6px"><button class="btn tonal" style="min-height:38px;padding:0 14px" data-a="importProfile">Import</button><button class="btn primary" style="min-height:38px;padding:0 14px" data-a="openOverlay" data-v="newProfile">+ New</button></div></div>
  <p class="small faint" style="margin:8px 2px 14px">Tap a profile to edit it. ★ marks the one used each night.</p>
  ${S.profiles.map((p, i) => {
    const d = S.drafts[p.id];
    const segs = compile(p, nightAbs(p.bed), nightAbs(p.wake));
    const tonight = S.tonightProfile === p.id;
    return `<div class="card profile-card">
      <div class="row">
        <button class="star${p.fav ? ' on' : ''}" aria-label="${p.fav ? 'Default profile' : 'Make default'}" data-a="fav" data-v="${p.id}">${p.fav ? '★' : '☆'}</button>
        <button class="grow" style="text-align:left" data-a="editProfile" data-v="${p.id}"><span class="name">${esc(p.name)}</span>${d && d.dirty ? ' <span class="pill warn">Unsaved</span>' : ''}</button>
        ${tonight ? '<span class="pill accent">Tonight</span>' : ''}
        <button class="more" aria-label="More for ${esc(p.name)}" data-a="menu" data-v="profile:${p.id}:${i}">⋯</button>
      </div>
      <button style="display:block;width:100%;margin-top:10px" data-a="editProfile" data-v="${p.id}">
        ${programmeChart(segs)}
        <div class="row between small" style="margin-top:8px"><span class="muted">${hhmm(p.bed)} → ${hhmm(p.wake)}${p.wakeWithAlarm ? ' · or your alarm' : ''}</span>${tonight ? `<span class="faint">${segs.length} steps</span>` : ''}</div>
        <div class="days">${DAYS.map((x, k) => `<span class="${p.days[k] ? 'on' : ''}">${x}</span>`).join('')}</div>
      </button>
      ${tonight ? '' : `<button class="chip" style="position:absolute;right:14px;bottom:44px;min-height:30px;font-size:13px" data-a="useTonight" data-v="${p.id}">Use tonight</button>`}
    </div>`; }).join('')}`;

PAGES.editor = (pg) => {
  const d = S.drafts[pg.id]; if (!d) return '<p>Profile not found.</p>';
  const p = d.p;
  const segs = compile(p, nightAbs(p.bed), nightAbs(p.wake));
  const mid = segs.filter((s) => s.phase === 'middle');
  const midLen = mid.length ? mid[mid.length - 1].b - mid[0].a : 0;
  const wakeLen = sum(p.wakeUp, (s) => s.dur), afterLen = sum(p.after, (s) => s.dur), startLen = sum(p.start, (s) => s.dur);
  const stepRow = (s, phase, i) => {
    const seg = segs.find((x) => x.phase === phase && x.i === i);
    return `<button class="steprow" style="--c:${modeColor(s.mode, s.temp)}" data-a="openStep" data-v="${phase}:${i}">
      ${modeIcon(s.mode)}<span class="grow"><span class="t">${esc(stepName(s))}</span><br><span class="s">${s.mode === 'wait' ? '' : `Fan ${s.fan}% · `}${dur(s.dur)}${seg ? ` · ${hhmm(seg.a)}–${hhmm(seg.b)}` : ''}</span></span><span class="faint">›</span></button>`;
  };
  const phase = (key, title, len, steps) => `<div class="phase-head"><span class="kicker">${title} <b>${len ? dur(len).toUpperCase() : ''}</b></span></div>
    ${steps.map((s, i) => stepRow(s, key, i)).join('')}<button class="add-step" data-a="openOverlay" data-v="addStep:${key}">+ Add a step</button>`;
  const m = p.middle;
  return `${topbar('Profiles', `<button class="btn primary" style="min-height:38px" data-a="saveProfile">Save</button>`)}
  <h1 class="h-page" style="margin-top:2px">${esc(p.name || 'New profile')}</h1>
  <div class="h-sec" style="margin-top:4px">Name</div>
  <input class="field" data-in="pName" value="${esc(p.name)}" aria-label="Profile name" maxlength="40">
  <div class="chips" style="margin-top:10px">${[['any', 'Any time'], ['summer', 'Summer'], ['winter', 'Winter'], ['spring', 'Spring/autumn']].map(([k, l]) => `<button class="chip${p.season === k ? ' on' : ''}" data-a="pSeason" data-v="${k}">${l}</button>`).join('')}</div>
  <div style="height:10px"></div>
  <div class="card">${programmeChart(segs)}<div class="planTimes"><span>Start <b>${hhmm(p.bed)}</b></span><span>Wake <b>${hhmm(p.wake)}</b></span><span>Off <b>${hhmm(planEnd(segs))}</b></span></div></div>
  <div class="h-sec">Timing</div>
  <div class="card">
    <div class="row between"><span>Usual bedtime</span><div class="row" style="gap:6px"><button class="chip" aria-label="Earlier bedtime" data-a="pTime" data-v="bed:-15">−</button><b style="width:52px;text-align:center">${hhmm(p.bed)}</b><button class="chip" aria-label="Later bedtime" data-a="pTime" data-v="bed:15">+</button></div></div>
    <div class="divider"></div>
    <div class="row between"><span class="grow">Wake with my alarm<br><span class="small faint">Uses the next alarm in your clock app</span></span>${sw(p.wakeWithAlarm, 'pToggle', 'wakeWithAlarm', 'Wake with my alarm')}</div>
    <div class="divider"></div>
    <div class="row between"><span>${p.wakeWithAlarm ? 'Wake time with no alarm' : 'Wake time'}</span><div class="row" style="gap:6px"><button class="chip" aria-label="Earlier wake" data-a="pTime" data-v="wake:-15">−</button><b style="width:52px;text-align:center">${hhmm(p.wake)}</b><button class="chip" aria-label="Later wake" data-a="pTime" data-v="wake:15">+</button></div></div>
    <div class="divider"></div>
    <div class="small muted" style="margin-bottom:8px">Nights it's used</div>
    <div class="days edit">${DAYS.map((x, k) => `<span role="button" tabindex="0" class="${p.days[k] ? 'on' : ''}" data-a="pDay" data-v="${k}">${x}</span>`).join('')}</div>
  </div>
  ${phase('start', 'Start', startLen, p.start)}
  <div class="phase-head"><span class="kicker">Through the night <b>${midLen ? dur(midLen).toUpperCase() : ''}</b></span></div>
  <button class="steprow" style="--c:${modeColor(m.mode, m.temp)}" data-a="openOverlay" data-v="middle">
    <span class="grow"><span class="t">${MODES[m.mode].label} ${temp(m.temp)}${m.tempTo !== m.temp ? ` → ${temp(m.tempTo)}` : ''}</span><br><span class="s">Fan ${m.fanFrom}% → ${m.fanTo}% · ${m.steps} step${m.steps === 1 ? '' : 's'} · stretches to fit</span></span><span class="faint">›</span></button>
  ${phase('wakeUp', 'Wake up', wakeLen, p.wakeUp)}
  ${phase('after', 'After waking', afterLen, p.after)}
  <div class="h-sec">Limits</div>
  <div class="card">
    <p class="small faint" style="margin:0 0 8px">The whole night stays inside these.</p>
    ${slider('limFanMax', 'Highest fan', p.limits.fanMax, 20, 100, 5, 'fan')}
    ${slider('limTMax', 'Highest temperature', p.limits.tMax, 25, 43, .5, 'temp')}
    <button class="btn ghost" style="margin-top:4px" data-a="resetLimits">Reset limits</button>
  </div>
  <div class="h-sec">Turbo</div>
  <div class="card row between"><span class="grow">Repeat Turbo past 10 minutes<br><span class="small faint">Turbo runs 10 minutes at a time on the BedJet</span></span>${sw(p.repeatTurbo, 'pToggle', 'repeatTurbo', 'Repeat Turbo')}</div>
  ${d.isNew ? '' : '<button class="btn danger block" style="margin-top:6px" data-a="deleteProfileAsk">Delete profile</button>'}`;
};

PAGES.settings_home = () => {
  const allowed = ['bt', 'notif', 'alarms', 'battery'].filter((k) => S.setup[k]).length;
  const rows = [
    ['device', 'bt', 'BedJet 3', `${S.outOfRange ? 'Out of range' : 'Demo BedJet'} · slot ${S.settings.slot}`],
    ['nightwake', 'clock', 'Night and wake-up', S.settings.autoStart.on ? 'Auto-start on' : 'Alarm, reminders, auto-start'],
    ['appearance', 'palette', 'Appearance', `${{ dark: 'Dark', light: 'Light', system: 'System' }[S.settings.theme]} · ${PALETTES[S.settings.palette].name}`],
    ['permissions', 'shield', 'Permissions', `${allowed} of 4 allowed`],
    ['backups', 'box', 'Profiles and backups', `${S.backups.length} snapshots`],
    ['notifications', 'bell', 'Notifications', `${S.settings.wakeButtons.length} wake-up buttons`],
    ['sleep', 'sleep', 'Night history', `${S.nights.length} nights`],
    ['health', 'heart', 'Health Connect', S.settings.hcRead ? 'On' : 'Off'],
    ['about', 'info', 'Help and about', 'Version 1.3.0'],
  ];
  return `<h1 class="h-page">Settings</h1><div class="list">${rows.map(([k, ic, t, s]) => `<button class="listrow" data-a="settingsPage" data-v="${k}"><span class="ic">${svg(ic)}</span><span class="grow"><span class="t">${t}</span><br><span class="s">${esc(s)}</span></span><span class="chev">›</span></button>`).join('')}</div>`;
};
const setRow = (t, sub, right) => `<div class="listrow" style="cursor:default"><span class="grow"><span class="t">${t}</span>${sub ? `<br><span class="s">${sub}</span>` : ''}</span>${right}</div>`;

PAGES.device = () => `${topbar('Settings')}<h1 class="h-page">BedJet 3</h1>
  <div class="card"><div class="row"><span class="dot${S.outOfRange ? '' : ' live'}"></span><b class="grow">${S.outOfRange ? 'Out of range' : 'Demo BedJet · connected'}</b></div>
  <p class="small faint" style="margin:8px 0 0">Commands connect first and only count as done when the BedJet reports back.</p></div>
  <div class="list">
    ${setRow('Lights', 'The BedJet’s display and buttons', sw(S.settings.lights, 'setBool', 'lights', 'Lights'))}
    ${setRow('Beeps', 'Sounds when settings change', sw(S.settings.beeps, 'setBool', 'beeps', 'Beeps'))}
    ${setRow('Pretend it is out of range', 'Demo only: see what happens when the BedJet can’t be reached', sw(S.outOfRange, 'toggleRange', '', 'Out of range'))}
  </div>
  <div class="h-sec">Programme slot</div>
  <div class="card"><p class="small faint" style="margin:0 0 10px">Tonight's plan is written to one BedJet programme slot. What was in it is saved the first time.</p>
  <div class="seg">${[1, 2, 3].map((k) => `<button class="${S.settings.slot === k ? 'on' : ''}" data-a="slot" data-v="${k}">Slot ${k}</button>`).join('')}</div>
  <button class="btn ghost" style="margin-top:8px" data-a="toastOnly" data-v="Slot ${S.settings.slot} put back to what it held before Nocturne">Put back the original slot ${S.settings.slot}</button></div>`;

const appRow = (k) => {
  const a = ALARM_APPS[k], on = S.settings.alarmApps.includes(k);
  return `<button class="listrow" role="checkbox" aria-checked="${on}" data-a="toggleAlarmApp" data-v="${k}" style="text-align:left">
    <span class="appicon" style="background:${a.icon}" aria-hidden="true">${a.name[0]}</span>
    <span class="grow"><span class="t">${a.name}</span>${a.hint ? `<br><span class="s">${a.hint}</span>` : ''}</span>
    <span class="tickbox${on ? ' on' : ''}" aria-hidden="true"></span></button>`;
};
PAGES.nightwake = () => {
  const st = S.settings, a = st.autoStart;
  return `${topbar('Settings')}<h1 class="h-page">Night and wake-up</h1>
  <div class="h-sec">Alarm apps</div>
  <p class="small faint" style="margin:0 4px 8px">Tick the apps whose alarms set your wake-up. Alarms from apps you haven’t ticked, such as calendars and reminders, are never used.</p>
  <div class="kicker" style="margin:0 4px 6px">Clock apps</div>
  <div class="list">${Object.entries(ALARM_APPS).filter(([, a]) => a.clock).map(([k]) => appRow(k)).join('')}</div>
  <div class="kicker" style="margin:12px 4px 6px">Other apps that set alarms</div>
  <div class="list">${Object.entries(ALARM_APPS).filter(([, a]) => !a.clock).map(([k]) => appRow(k)).join('')}</div>
  <div class="card" style="margin-top:12px"><p class="small faint" style="margin:0 0 8px">Demo alarm set by:</p>
  <div class="seg">${Object.entries(ALARM_APPS).map(([k, a]) => `<button class="${st.alarmFrom === k ? 'on' : ''}" data-a="alarmFrom" data-v="${k}">${a.name}</button>`).join('')}</div>
  <p class="small faint" style="margin:10px 0 8px">Demo alarm time (moving it during a night rewrites the plan):</p>
  <div class="chips">${[[null, 'No alarm'], [6 * 60 + 30, '06:30'], [6 * 60 + 45, '06:45'], [7 * 60 + 15, '07:15']].map(([v, l]) => `<button class="chip${st.alarm === v ? ' on' : ''}" data-a="setAlarm" data-v="${v == null ? '' : v}">${l}</button>`).join('')}</div></div>
  <div class="list">
    ${setRow('Bedtime reminder', '30 minutes before your profile’s bedtime', sw(st.reminder, 'setBool', 'reminder', 'Bedtime reminder'))}
  </div>
  <div class="h-sec">Auto-start</div>
  <div class="list">
    ${setRow('Start the night by itself', a.on ? (a.mode === 'fixed' ? `At ${hhmm(a.at)}` : `${dur(a.before)} before your alarm`) : 'Off', sw(a.on, 'autoOn', '', 'Auto-start'))}
    ${a.on ? `<div class="listrow" style="display:block"><div class="seg">${[['fixed', 'At a fixed time'], ['before', 'Before my alarm']].map(([k, l]) => `<button class="${a.mode === k ? 'on' : ''}" data-a="autoMode" data-v="${k}">${l}</button>`).join('')}</div>
      <div class="row between" style="margin-top:10px"><span class="small muted">${a.mode === 'fixed' ? 'Time' : 'How long before'}</span><div class="row" style="gap:6px"><button class="chip" data-a="autoTime" data-v="-15" aria-label="Earlier">−</button><b style="min-width:64px;text-align:center">${a.mode === 'fixed' ? hhmm(a.at) : dur(a.before)}</b><button class="chip" data-a="autoTime" data-v="15" aria-label="Later">+</button></div></div></div>
    ${setRow('Only while charging', '', sw(a.charging, 'autoCharging', '', 'Only while charging'))}` : ''}
  </div>`;
};

PAGES.appearance = () => {
  const st = S.settings;
  return `${topbar('Settings')}<h1 class="h-page">Appearance</h1>
  <div class="card"><div class="kicker" style="margin-bottom:8px">Theme</div><div class="seg">${[['system', 'System'], ['dark', 'Dark'], ['light', 'Light']].map(([k, l]) => `<button class="${st.theme === k ? 'on' : ''}" data-a="theme" data-v="${k}">${l}</button>`).join('')}</div>
  <p class="tiny faint" style="margin:8px 0 0">In the demo, System follows the demo clock: dark from 19:00 to 07:00.</p></div>
  <div class="h-sec">Night palette</div>
  ${Object.entries(PALETTES).map(([k, p]) => `<button class="choice${st.palette === k ? ' on' : ''}" data-a="palette" data-v="${k}">
    <span class="sw" style="background:linear-gradient(${p.glow},${p.ground})"></span><span class="sw" style="background:${p.accent};width:8px"></span><b class="grow">${p.name}</b>${st.palette === k ? '<span class="pill accent">In use</span>' : ''}</button>`).join('')}
  <div class="h-sec">Day palette</div>
  <div class="choice on"><span class="sw" style="background:linear-gradient(#E2E5E9,#CED2D8)"></span><span class="sw" style="background:#1F7CC2;width:8px"></span><b class="grow">Overcast</b></div>
  <div class="list" style="margin-top:12px">${setRow('Show °F', 'Temperatures in Fahrenheit', sw(st.fahrenheit, 'setBool', 'fahrenheit', 'Show Fahrenheit'))}</div>`;
};

PAGES.permissions = () => `${topbar('Settings')}<h1 class="h-page">Permissions</h1>
  <div class="list">${[['bt', 'Nearby devices', 'Find and talk to your BedJet'], ['notif', 'Notifications', 'Night status and wake-up buttons'], ['alarms', 'Alarms and reminders', 'Start and change the night on time'], ['battery', 'Unrestricted battery', 'Lets overnight alarm changes reach the BedJet']]
    .map(([k, t, s]) => setRow(t, s, S.setup[k] ? '<span class="pill good">Allowed</span>' : `<button class="btn tonal" style="min-height:36px" data-a="setup" data-v="${k}">Allow</button>`)).join('')}</div>
  <p class="small faint" style="margin:4px 2px">There is no internet permission. Everything stays on the phone.</p>`;

PAGES.backups = () => `${topbar('Settings')}<h1 class="h-page">Profiles and backups</h1>
  <div class="list">${setRow('Automatic backups', 'A snapshot each night at 03:00', sw(S.settings.autoBackup, 'setBool', 'autoBackup', 'Automatic backups'))}</div>
  <div class="btn-row"><button class="btn primary" data-a="backupNow">Back up now</button><button class="btn tonal" data-a="toastOnly" data-v="On a phone this saves a file where you choose">Export…</button></div>
  <button class="btn ghost block" style="margin-top:6px" data-a="toastOnly" data-v="On a phone this opens a backup file you choose">Import a backup…</button>
  <div class="h-sec">Snapshots</div>
  <div class="list">${S.backups.map((b) => setRow(esc(b.when), `${b.kind} · ${S.profiles.length} profiles`, '<button class="btn ghost" data-a="toastOnly" data-v="Restored (demo)">Restore</button>')).join('')}</div>`;

PAGES.notifications = () => `${topbar('Settings')}<h1 class="h-page">Notifications</h1>
  <div class="card"><div class="kicker">Wake-up buttons</div><p class="small faint" style="margin:6px 0 10px">Choose up to three. They appear on the wake-up notification.</p>
  <div class="chips">${Object.entries(WAKE_BUTTONS).map(([k, l]) => `<button class="chip${S.settings.wakeButtons.includes(k) ? ' on' : ''}" data-a="wakeBtn" data-v="${k}">${S.settings.wakeButtons.includes(k) ? '✓ ' : ''}${l}</button>`).join('')}</div>
  <button class="btn tonal block" style="margin-top:12px" data-a="previewWake">Preview the wake-up notification</button></div>
  <div class="list">${setRow('Quiet night status', 'Keep the night notification silent and minimised', sw(S.settings.quietStatus, 'setBool', 'quietStatus', 'Quiet night status'))}</div>`;

PAGES.health = () => `${topbar('Settings')}<h1 class="h-page">Health Connect</h1>
  <p class="small faint" style="margin:0 2px 12px">Optional, and off by default in the app. On Android 14 or later, you can allow Nocturne to read sleep sessions and stages recorded by another app. This preview uses sample records.</p>
  <div class="list">
    ${setRow('Show sleep stages', 'Read sleep from Health Connect for Night history', sw(S.settings.hcRead, 'setBool', 'hcRead', 'Show sleep stages'))}
  </div>
  <p class="small faint" style="margin:10px 2px 0">Nocturne only reads from Health Connect. It never writes or changes anything there.</p>`;

PAGES.about = () => `${topbar('Settings')}<h1 class="h-page">Help and about</h1>
  <div class="card"><div style="font:700 22px Bricolage,Figtree">Nocturne</div><div class="small muted">Version 1.3.0</div>
  <p class="small faint">A free, open-source app for the BedJet 3. Not affiliated with or endorsed by BedJet LLC.</p>
  <p class="small" style="color:var(--warn);margin-bottom:0">Interactive browser demo with a simulated BedJet. Based on Nocturne ${esc(document.documentElement.dataset.build)} · ${esc(document.documentElement.dataset.commit)} · ${esc(document.documentElement.dataset.generated)}.</p></div>
  <div class="list">
    <a class="listrow" style="color:inherit;text-decoration:none" href="https://github.com/Willzy12h/bedjet-android/releases/latest" target="_blank" rel="noopener"><span class="grow"><span class="t">Check for a newer build</span><br><span class="s">Opens the releases in your browser, newest first, to see available versions and download the APK</span></span><span class="chev">↗</span></a>
    <a class="listrow" style="color:inherit;text-decoration:none" href="https://github.com/Willzy12h/bedjet-android/blob/main/PRIVACY.md" target="_blank" rel="noopener"><span class="grow"><span class="t">Privacy</span><br><span class="s">No servers, accounts or analytics</span></span><span class="chev">↗</span></a>
    <a class="listrow" style="color:inherit;text-decoration:none" href="https://github.com/Willzy12h/bedjet-android#readme" target="_blank" rel="noopener"><span class="grow"><span class="t">Project page</span><br><span class="s">Source, licence and credits</span></span><span class="chev">↗</span></a>
  </div>`;

/* ---------------- Overlays ---------------- */
const OVERLAYS = {};
const sheet = (body) => `<div class="sheet" role="dialog" aria-modal="true"><div class="grab"></div>${body}</div>`;
const dialog = (body) => `<div class="dialog" role="alertdialog" aria-modal="true">${body}</div>`;

OVERLAYS.pickProfile = () => sheet(`<h2>Tonight's profile</h2><p class="small faint" style="margin:0 0 12px">Only changes tonight. ★ in Profiles sets the usual one.</p>
  ${S.profiles.map((p) => `<button class="choice${S.tonightProfile === p.id ? ' on' : ''}" data-a="pickProfile" data-v="${p.id}"><span class="grow"><b>${esc(p.name)}</b><br><span class="small faint">${hhmm(p.bed)} → ${hhmm(p.wake)}</span></span>${p.fav ? '★' : ''}</button>`).join('')}`);

OVERLAYS.wake = () => {
  const p = S.night ? S.night.profile : tonightProfile();
  const cur = S.tonightWake ?? tod(wakeFor(p).at);
  return sheet(`<h2>${S.night ? 'Change wake' : 'Tonight-only wake'}</h2><p class="small faint" style="margin:0 0 14px">Only for tonight. ${S.night ? 'The plan on the BedJet is rewritten.' : 'Your profile and alarm stay as they are.'}</p>
  <div class="stepper"><button data-a="wakeAdj" data-v="-5" aria-label="5 minutes earlier">−</button><div class="v">${hhmm(cur)}</div><button data-a="wakeAdj" data-v="5" aria-label="5 minutes later">+</button></div>
  <div class="chips" style="margin:14px 0">${[6 * 60, 6 * 60 + 30, 7 * 60, 7 * 60 + 30, 8 * 60].map((v) => `<button class="chip${cur === v ? ' on' : ''}" data-a="wakeSet" data-v="${v}">${hhmm(v)}</button>`).join('')}</div>
  <div class="btn-row"><button class="btn tonal" data-a="wakeClear">${S.tonightWake != null ? 'Use alarm or profile' : 'Cancel'}</button><button class="btn primary" data-a="wakeDone">Done</button></div>`);
};

OVERLAYS.endNight = () => dialog(`<h2>End the night now?</h2><p class="muted" style="margin:0">The BedJet turns off and tonight is saved to Night history.</p>
  <div class="actions"><button class="btn ghost" data-a="back">Keep going</button><button class="btn ghost" style="color:var(--bad)" data-a="endNight">End night</button></div>`);

OVERLAYS.checkin = () => dialog(`<h2>How did the night feel?</h2><p class="muted" style="margin:0 0 6px">${esc(S.nights[0].profile)} · ${hhmm(S.nights[0].bed)}–${hhmm(S.nights[0].wake)} programme</p>
  <div class="stack" style="margin-top:12px">
    <button class="btn tonal block" data-a="feel" data-v="hot">Too hot</button>
    <button class="btn primary block" data-a="feel" data-v="right">Just right</button>
    <button class="btn tonal block" data-a="feel" data-v="cold">Too cold</button>
  </div><div class="actions"><button class="btn ghost" data-a="back">Cancel</button></div>`);

OVERLAYS.suggest = (o) => {
  const p = S.profiles.find((x) => x.id === o.pid) || tonightProfile();
  const m = p.middle;
  const dt = o.feel === 'hot' ? -1 : 1;
  const heaty = m.mode === 'heat' || m.mode === 'ext';
  const what = heaty ? `${MODES[m.mode].label} ${temp(m.temp)} → ${temp(m.temp + dt)}`
    : o.feel === 'hot' ? `Fan ${m.fanFrom}% → ${Math.min(100, m.fanFrom + 10)}% at the start of the middle` : `${MODES[m.mode].label} ${temp(m.temp)} → ${temp(Math.min(31, m.temp + 1))}`;
  return dialog(`<h2>Change Middle for future nights?</h2><p class="muted" style="margin:0">You said last night felt ${o.feel === 'hot' ? 'too hot' : 'too cold'}. Suggested change to ${esc(p.name)}:</p>
  <div class="card tight" style="margin:12px 0 0;font-weight:700">${esc(what)}</div>
  <div class="stack" style="margin-top:12px"><button class="btn primary block" data-a="applySuggest" data-v="${o.feel}">Apply to profile</button><button class="btn ghost block" data-a="back">Keep profile as it is</button></div>`);
};

OVERLAYS.boost = (o) => dialog(`<h2>Edit Boost</h2><p class="muted" style="margin:0 0 10px">Turbo heat for 10 minutes, then Heat for <b class="boost-v">${(o.draftMin??S.boost.heatMin)} minutes</b>.</p>
  ${slider('boostMin', 'Heat afterwards', (o.draftMin??S.boost.heatMin), 0, 20, 1, 'min', { ends: ['None', '20 min'] })}
  <div class="actions"><button class="btn ghost" data-a="back">Cancel</button><button class="btn ghost" data-a="saveBoost">Save</button></div>`);

OVERLAYS.preset = (o) => {
  const pr = S.presets.find((x) => x.id === o.id);
  const md = MODES[pr.mode];
  return sheet(`<h2>${md.label} preset</h2><p class="small faint" style="margin:0 0 12px">Shown on Tonight, the widget and shortcuts.</p>
  ${pr.mode === 'turbo' ? '' : `<div class="kicker">Temperature</div><div class="stepper" style="margin:8px 0 14px"><button data-a="presetTemp" data-v="-0.5" aria-label="Cooler">−</button><div class="v">${temp(pr.temp)}</div><button data-a="presetTemp" data-v="0.5" aria-label="Warmer">+</button></div>`}
  <div class="kicker">How long</div><div class="chips" style="margin-top:8px">${(pr.mode === 'turbo' ? [5, 10] : [15, 30, 60, 120, 240, 720]).map((v) => `<button class="chip${pr.dur === v ? ' on' : ''}" data-a="presetDur" data-v="${v}">${dur(v)}</button>`).join('')}</div>
  <button class="btn primary block" style="margin-top:16px" data-a="back">Done</button>`);
};

OVERLAYS.customRun = () => sheet(`<h2>Run for</h2><div class="stepper" style="margin:14px 0"><button data-a="customRun" data-v="-15" aria-label="Shorter">−</button><div class="v">${dur(S.remote.runFor)}</div><button data-a="customRun" data-v="15" aria-label="Longer">+</button></div>
  <button class="btn primary block" data-a="customRunDone">Done</button>`);

OVERLAYS.newProfile = () => sheet(`<h2>New profile</h2><p class="small faint" style="margin:0 0 12px">Start from a seasonal preset and make it yours.</p>
  ${Object.entries(PRESETS).map(([k, p]) => { const segs = compile(makeProfile(k, 'x'), nightAbs(p.bed), nightAbs(p.wake));
    return `<button class="choice" style="display:block;text-align:left" data-a="newProfile" data-v="${k}"><b>${esc(p.name)}</b><div style="margin-top:8px">${programmeChart(segs)}</div></button>`; }).join('')}`);

OVERLAYS.deleteProfile = () => dialog(`<h2>Delete this profile?</h2><p class="muted" style="margin:0">${esc(S.drafts[curPage().id]?.p.name || '')} is removed. A backup snapshot keeps a copy.</p>
  <div class="actions"><button class="btn ghost" data-a="back">Cancel</button><button class="btn ghost" style="color:var(--bad)" data-a="deleteProfile">Delete</button></div>`);
OVERLAYS.deleteProfileById = (o) => dialog(`<h2>Delete this profile?</h2><p class="muted" style="margin:0">${esc(S.profiles.find((p) => p.id === o.id)?.name || '')} is removed. A backup snapshot keeps a copy.</p>
  <div class="actions"><button class="btn ghost" data-a="back">Cancel</button><button class="btn ghost" style="color:var(--bad)" data-a="deleteProfileById" data-v="${o.id}">Delete</button></div>`);

OVERLAYS.discard = () => dialog(`<h2>Discard changes?</h2><p class="muted" style="margin:0">Your changes to this profile haven't been saved.</p>
  <div class="actions"><button class="btn ghost" data-a="back">Keep editing</button><button class="btn ghost" style="color:var(--bad)" data-a="discard">Discard</button><button class="btn ghost" data-a="saveProfile">Save</button></div>`);

OVERLAYS.addStep = (o) => {
  const choices = [['turbo', 43, 100, 10, 'Turbo 43°C · 10 min'], ['heat', 32, 40, 30, 'Heat 32°C · 30 min'], ['ext', 30, 30, 60, 'Long heat 30°C · any length'], ['cool', 22, 40, 30, 'Cool 22°C · 30 min'], ['dry', 28, 40, 30, 'Dry 28°C · 30 min'], ['wait', null, 0, 30, 'Pause 30 min']];
  return sheet(`<h2>Add a step</h2>
  <div class="seg" style="margin:10px 0 14px">${[['start', 'Start'], ['wakeUp', 'Wake up'], ['after', 'After waking']].map(([k, l]) => `<button class="${o.phase === k ? 'on' : ''}" data-a="addPhase" data-v="${k}">${l}</button>`).join('')}</div>
  ${choices.map(([m, t, f, d, l], i) => `<button class="choice${o.pick === i ? ' on' : ''}" data-a="addPick" data-v="${i}"><span class="sw" style="background:${modeColor(m, t)};width:6px;height:28px"></span><b class="grow">${l}</b></button>`).join('')}
  <button class="btn primary block" style="margin-top:8px" data-a="addStep" ${o.pick == null ? 'disabled style="opacity:.5;margin-top:8px"' : ''}>Next: set it up</button>`);
};

OVERLAYS.step = (o) => {
  const d = S.drafts[curPage().id]; if (!d) return '';
  const s = d.p[o.phase][o.i]; if (!s) return '';
  const md = MODES[s.mode];
  const segs = compile(d.p, nightAbs(d.p.bed), nightAbs(d.p.wake));
  const seg = segs.find((x) => x.phase === o.phase && x.i === o.i);
  const title = { start: 'Start step', wakeUp: 'Wake-up step', after: 'After waking step' }[o.phase];
  const maxDur = s.mode === 'turbo' && !d.p.repeatTurbo ? 10 : 240;
  return sheet(`<h2>${title}</h2>
  <div class="seg" style="margin:12px 0 16px">${['turbo', 'heat', 'ext', 'cool', 'dry', 'wait'].map((m) => `<button class="${s.mode === m ? 'on' : ''}" data-a="stepMode" data-v="${m}">${MODES[m].short}</button>`).join('')}</div>
  ${s.mode === 'wait' ? '<p class="muted">The BedJet rests for this long.</p>' : `
  <div class="kicker">Temperature</div>
  <div class="stepper" style="margin:8px 0 14px"><button data-a="stepTemp" data-v="-0.5" aria-label="Cooler" ${s.mode === 'turbo' ? 'disabled style="opacity:.35"' : ''}>−</button><div class="v" style="color:${modeColor(s.mode, s.temp)}">${temp(s.temp)}</div><button data-a="stepTemp" data-v="0.5" aria-label="Warmer" ${s.mode === 'turbo' ? 'disabled style="opacity:.35"' : ''}>+</button></div>
  ${s.mode === 'turbo' ? '' : `<p class="tiny faint" style="margin:-8px 0 12px;text-align:center">${md.label}: ${temp(md.min)} to ${temp(Math.min(md.max, d.p.limits.tMax))}</p>`}
  ${slider('stepFan', 'Fan', s.fan, Math.max(5, d.p.limits.fanMin), d.p.limits.fanMax, 5, 'fan')}`}
  <div class="kicker" style="margin-top:12px">How long</div>
  <div class="stepper" style="margin:8px 0 10px"><button data-a="stepDur" data-v="-5" aria-label="Shorter">−</button><div class="v">${dur(s.dur)}</div><button data-a="stepDur" data-v="5" aria-label="Longer">+</button></div>
  <div class="chips">${[30, 45, 60, 120].filter((v) => v <= maxDur).map((v) => `<button class="chip${s.dur === v ? ' on' : ''}" data-a="stepDurSet" data-v="${v}">${dur(v)}</button>`).join('')}</div>
  ${seg ? `<p class="small muted" style="margin:14px 0 0">Runs ${hhmm(seg.a)} – ${hhmm(seg.b)}. The night adjusts to fit.</p>` : ''}
  <div class="btn-row"><button class="btn danger" data-a="deleteStep">Delete step</button><button class="btn primary" data-a="back">Done</button></div>`);
};

OVERLAYS.middle = () => {
  const d = S.drafts[curPage().id]; if (!d) return '';
  const m = d.p.middle, md = MODES[m.mode];
  return sheet(`<h2>Through the night</h2><p class="small faint" style="margin:0 0 12px">Stretches or shrinks to fill the time between Start and Wake up.</p>
  <div class="seg" style="margin-bottom:14px">${['heat', 'ext', 'cool', 'dry'].map((k) => `<button class="${m.mode === k ? 'on' : ''}" data-a="midMode" data-v="${k}">${MODES[k].short}</button>`).join('')}</div>
  ${slider('midTemp', 'Temperature at the start', m.temp, md.min, Math.min(md.max, d.p.limits.tMax), .5, 'temp', { fill: modeColor(m.mode, m.temp) })}
  ${slider('midTempTo', 'Temperature by the end', m.tempTo, md.min, Math.min(md.max, d.p.limits.tMax), .5, 'temp', { fill: modeColor(m.mode, m.tempTo) })}
  ${slider('midFanFrom', 'Fan at the start', m.fanFrom, 5, d.p.limits.fanMax, 5, 'fan')}
  ${slider('midFanTo', 'Fan by the end', m.fanTo, 5, d.p.limits.fanMax, 5, 'fan')}
  <div class="row between" style="margin-top:12px"><span>Change in steps</span><div class="row" style="gap:6px"><button class="chip" data-a="midSteps" data-v="-1" aria-label="Fewer steps">−</button><b style="width:24px;text-align:center">${m.steps}</b><button class="chip" data-a="midSteps" data-v="1" aria-label="More steps">+</button></div></div>
  <button class="btn primary block" style="margin-top:16px" data-a="back">Done</button>`);
};

OVERLAYS.menu = (o) => {
  let items = [];
  if (o.id === 'nightMore') items = [['Skip to the next step', 'skipStep'], ['Stop tracking (BedJet keeps running)', 'stopTracking']];
  else if (o.id.startsWith('profile:')) {
    const [, pid, idx] = o.id.split(':'); const i = Number(idx);
    items = [['Edit', 'editProfile', pid], ...(i > 0 ? [['Move up', 'moveProfile', `${pid}:-1`]] : []), ...(i < S.profiles.length - 1 ? [['Move down', 'moveProfile', `${pid}:1`]] : []),
      ['Duplicate', 'dupProfile', pid], ['Keep on BedJet slot…', 'toastOnly', 'Kept on BedJet slot 2 (demo)'], ['Delete', 'askDeleteById', pid, 'bad']];
  }
  const style = o.y > 520 ? `bottom:${o.sh - o.y + 4}px` : `top:${o.y + o.h + 4}px`;
  return `<div class="menu" role="menu" style="right:${Math.max(10, o.sw - o.x - o.w)}px;${style}">${items.map(([l, a, v, c]) => `<button role="menuitem" class="${c || ''}" data-a="menuPick" data-v="${a}|${v ?? ''}">${esc(l)}</button>`).join('')}</div>`;
};

/* ---------------- Home screen ---------------- */
function homeScreen() {
  const bj = S.bedjet, on = bj.mode !== 'off';
  const state = S.night ? `Night · ${stepName(segAt(nightSegs(), S.clock) || nightSegs()[0])}` : on ? `${stepName(bj)} · fan ${bj.fan}%` : 'Idle';
  const tiles = [['turbo', 'Turbo', '10 min', 'var(--heat4)'], ['heat', 'Heat', temp(32), 'var(--heat2)'], ['cool', 'Cool', temp(22), 'var(--cool)'], ['dry', 'Dry', temp(28), 'var(--dry)'], ['boost', 'Boost', 'Turbo + Heat', 'var(--heat3)'], ['start', 'Start', 'tonight', 'var(--accent)']];
  const d = new Date(2026,11,4); if (S.clock >= DAY) d.setDate(d.getDate() + 1);
  return `<div class="home">
    <div class="statusbar" style="color:#fff"><span>${hhmm(S.clock)}</span><span class="small">Pretend home screen</span></div>
    <div class="wall">
      <div class="clock">${hhmm(S.clock)}</div><div class="date">${S.clock >= DAY ? 'Tuesday' : 'Monday'} ${d.getDate()} ${MONTHS[d.getMonth()]}</div>
      <div class="widget${S.outOfRange ? ' grey' : ''}">
        <div class="row between"><b>Nocturne</b><span class="small" style="color:var(--ink2)">${S.outOfRange ? 'Out of range · tap to reconnect' : esc(state)}</span></div>
        <div class="row" style="gap:16px;margin-top:6px"><span style="font:700 28px Bricolage,Figtree">${temp(Math.round(S.air * 2) / 2)}</span><span class="small" style="color:var(--ink3)">Air from the BedJet</span></div>
        <div class="wtiles">${tiles.map(([k, t, s, c]) => `<button class="wtile" style="--c:${c}" data-a="widget" data-v="${k}"><div class="t">${t}</div><div class="s">${esc(s)}</div></button>`).join('')}</div>
        <button class="wtile" style="--c:var(--off);width:100%;margin-top:8px;min-height:44px" data-a="widget" data-v="off"><div class="t">Off</div></button>
      </div>
      <div class="row" style="gap:14px;align-items:flex-start">
        <button class="widget${S.outOfRange ? ' grey' : ''}" style="width:96px;height:96px;padding:10px;text-align:left;--c:var(--heat3)" data-a="widget" data-v="boost"><div style="font-weight:700">Boost</div><div class="small" style="color:var(--ink3)">1 × 1</div></button>
        <div class="grow small" style="opacity:.8;padding-top:6px">Widgets go grey when the BedJet is out of range. A tap reconnects first, then runs what you tapped.<br><br><button class="chip" style="color:#fff;border-color:rgba(255,255,255,.3)" data-a="toggleRange">${S.outOfRange ? 'Bring the BedJet back' : 'Pretend it is out of range'}</button></div>
      </div>
      <div class="apps">
        <button data-a="openApp" aria-label="Open Nocturne"><span class="icon nocturne"><svg viewBox="0 0 24 24"><path d="M20 14.5A8 8 0 0 1 9.5 4a8 8 0 1 0 10.5 10.5z"/></svg></span>Nocturne</button>
        <button data-a="toastOnly" data-v="Just part of the pretend home screen"><span class="icon">⏰</span>Clock</button>
        <button data-a="toastOnly" data-v="Just part of the pretend home screen"><span class="icon">⚙️</span>Settings</button>
        <button data-a="toastOnly" data-v="Just part of the pretend home screen"><span class="icon">❤️</span>Health</button>
      </div>
    </div></div>`;
}

/* ---------------- Render ---------------- */
let els = {};
function renderShell() {
  els.screen.innerHTML = `
  <div class="app">
    <header class="statusbar"><button class="brand" data-a="tab" data-v="tonight" aria-label="Nocturne Tonight"><span class="brandMark">${svg('moon')}</span>Nocturne</button><div class="headEnd"><span class="sb-time"></span><button class="simBtn" data-a="openOverlay" data-v="sim">${svg('remote')}Simulator</button></div></header>
    <div class="viewport"><div class="page" tabindex="-1"></div></div>
    <div class="democlock" aria-label="Demo time">
      <button class="play" data-a="play" aria-label="Play"></button>
      <span><span class="lbl">Demo time</span><br><span class="time"></span></span>
      <input class="slider" type="range" data-in="clock" min="${CLOCK_MIN}" max="${CLOCK_MAX}" step="1" aria-label="Demo time">
      <button class="speed" data-a="speed" aria-label="Speed"></button>
    </div>
    <nav class="tabbar">${[['tonight', 'Tonight', 'moon'], ['remote', 'Remote', 'remote'], ['profiles', 'Profiles', 'list'], ['settings', 'Settings', 'gear']].map(([k, l, ic]) => `<button data-a="tab" data-v="${k}" data-tab="${k}"><span class="pip">${svg(ic)}</span>${l}</button>`).join('')}</nav>
  </div>
  <div class="home-layer"></div>
  <div class="overlay-layer"></div>
  <div class="notif-layer"></div>
  <div class="toast-layer"></div>`;
  ['page', 'viewport', 'democlock', 'tabbar', 'app'].forEach((k) => { els[k] = $(`.${k}`, els.screen); });
  els.sbTime = $('.sb-time', els.screen); els.home = $('.home-layer', els.screen); els.overlay = $('.overlay-layer', els.screen);
  els.notif = $('.notif-layer', els.screen); els.toast = $('.toast-layer', els.screen);
}
let lastPageKey = '';
function isTyping() { const a = document.activeElement; return a && a.matches && a.matches('input:not([type=range])') && els.screen.contains(a); }
function render(anim = null, overlayChanged = false) {
  applyTheme();
  // Page
  const pg = curPage();
  els.page.dataset.route=pg.p; els.page.dataset.tab=R.tab; document.title=(pg.p==='home'?headings[R.tab]:pg.p.charAt(0).toUpperCase()+pg.p.slice(1))+' · Nocturne';
  const key = JSON.stringify([R.home, R.tab, R.paths[R.tab]]);
  const fn = PAGES[`${R.tab}_${pg.p}`] || PAGES[pg.p];
  const pageChanged = key !== lastPageKey;
  const activeControl=els.page.contains(document.activeElement)?document.activeElement:null;
  const focusKey=activeControl?.dataset.in?['in',activeControl.dataset.in]:activeControl?.dataset.a?['a',activeControl.dataset.a,activeControl.dataset.v]:null;
  if (!S.dragging && (pageChanged || !isTyping())) {
    const top = pageChanged ? 0 : els.page.scrollTop;
    els.page.innerHTML = fn ? fn(pg) : '';
    els.page.scrollTop = top;
    if(focusKey&&!pageChanged&&!R.overlay){const target=[...els.page.querySelectorAll('[data-in],[data-a]')].find(el=>el.dataset[focusKey[0]]===focusKey[1]&&(focusKey.length<3||el.dataset.v===focusKey[2]));if(target&&!target.disabled)target.focus({preventScroll:true})}
    if (pageChanged && anim) { els.page.classList.remove('enter-fwd', 'enter-back', 'enter-fade'); void els.page.offsetWidth; els.page.classList.add(`enter-${anim}`); }
    if (pageChanged) lastPageKey = key;
  }
  els.app.inert=!!R.overlay||!!R.home;
  // Tabs
  els.tabbar.querySelectorAll('button').forEach(b=>{b.classList.toggle('on',b.dataset.tab===R.tab);if(b.dataset.tab===R.tab)b.setAttribute('aria-current','page');else b.removeAttribute('aria-current')});
  // Home screen
  els.home.innerHTML = R.home ? homeScreen() : '';
  // Overlay
  if (!S.dragging || overlayChanged) {
    const o = R.overlay;
    if (!o) els.overlay.innerHTML = '';
    else if (!(isTyping() && els.overlay.contains(document.activeElement))) {
      const html = OVERLAYS[o.k] ? OVERLAYS[o.k](o) : '';
      const sc = $('.sheet', els.overlay)?.scrollTop || 0;
      els.overlay.innerHTML = `<div class="scrim${overlayChanged ? ' anim' : ''}" data-a="scrim"></div>${html}`;
      if (overlayChanged) els.overlay.querySelectorAll('.sheet,.dialog,.menu').forEach((x) => x.classList.add('anim'));
      else { const sh = $('.sheet', els.overlay); if (sh) sh.scrollTop = sc; }
      if (overlayChanged) setTimeout(() => { const f = els.overlay.querySelector('.menu button, .dialog button, .sheet button'); if (f && !els.overlay.contains(document.activeElement) && !matchMedia('(hover: none)').matches) f.focus({ preventScroll: true }); }, 30);
    }
  }
  const activeSheet=els.overlay.querySelector('[role=dialog],[role=alertdialog]');if(activeSheet){const title=activeSheet.querySelector('h2');if(title){title.id='sheetTitle';activeSheet.setAttribute('aria-labelledby','sheetTitle')}}
  renderClock();
}
function renderClock() {
  els.sbTime.textContent = hhmm(S.clock);
  const dc = els.democlock;
  $('.play', dc).innerHTML = S.playing ? '<svg viewBox="0 0 24 24"><rect x="5" y="4" width="5" height="16" rx="1"/><rect x="14" y="4" width="5" height="16" rx="1"/></svg>' : '<svg viewBox="0 0 24 24"><path d="M6 4l14 8-14 8z"/></svg>';
  $('.play', dc).setAttribute('aria-label', S.playing ? 'Pause demo time' : 'Play demo time');
  $('.time', dc).textContent = `${S.clock >= DAY ? 'Sat' : 'Fri'} ${hhmm(S.clock)}`;
  $('.speed', dc).textContent = `${S.speed} min/s`;
  const r = $('input', dc);
  if (!S.dragging || document.activeElement !== r) {
    r.value = S.clock; r.style.setProperty('--pct', `${((S.clock - CLOCK_MIN) / (CLOCK_MAX - CLOCK_MIN)) * 100}%`);
  }
  // Mark the night on the time bar.
  if (S.night && nightSegs().length) {
    const segs = nightSegs(); const a = ((segs[0].a - CLOCK_MIN) / (CLOCK_MAX - CLOCK_MIN)) * 100, b = ((planEnd(segs) - CLOCK_MIN) / (CLOCK_MAX - CLOCK_MIN)) * 100;
    r.style.setProperty('--fill', 'var(--accent)');
    r.title = `Night ${hhmm(segs[0].a)}–${hhmm(planEnd(segs))}`;
    r.style.background = `linear-gradient(to right, transparent ${a}%, color-mix(in srgb, var(--accent) 22%, transparent) ${a}%, color-mix(in srgb, var(--accent) 22%, transparent) ${b}%, transparent ${b}%)`;
    r.style.borderRadius = '8px';
  } else { r.style.background = ''; r.title = ''; }
}
function renderToast() { els.toast.innerHTML = S.toast ? `<div class="toast" role="status">${esc(S.toast)}</div>` : ''; }
function renderNotif() {
  const n = S.notif;
  els.notif.innerHTML = n ? `<div class="notif" role="status"><div class="app-name"><i></i>Nocturne · now<button style="margin-left:auto;font-size:16px;padding:0 4px" data-a="dismissNotif" aria-label="Dismiss">×</button></div>
    <div class="title">${esc(n.title)}</div><div class="small" style="color:var(--ink2)">${esc(n.text)}</div>
    ${n.acts && n.acts.length ? `<div class="acts">${n.acts.map((x) => `<button data-a="${x.a}" data-v="${esc(x.v || '')}">${esc(x.l)}</button>`).join('')}</div>` : ''}</div>` : '';
}
function applyTheme() {
  const st = S.settings;
  const dark=isNightPalette() || (st.dayPalette && st.dayPalette!=='overcast');
  const chosen=isNightPalette()?st.palette:st.dayPalette;
  const pal=dark ? {...DARK_INK,...PALETTES[chosen]} : OVERCAST;
  const key = JSON.stringify(pal);
  if (applyTheme.key === key) return; applyTheme.key = key;
  const v = { ground: pal.ground, glow: pal.glow, accent: pal.accent, sheet: pal.sheet, menu: pal.menu, 'on-primary': pal.onPrimary, ink: pal.ink, ink2: pal.ink2, ink3: pal.ink3,
    glass: pal.glass, glass2: pal.glass2, hair: pal.hair, cool: pal.cool, primary: pal.primary || pal.ink };
  Object.entries(v).forEach(([k, x]) => els.screen.style.setProperty(`--${k}`, x));
  els.screen.dataset.palette=dark?chosen:'overcast';
  els.screen.style.colorScheme = dark ? 'dark' : 'light';
}
function renderTry() {
  const ul = $('#try'); if (!ul) return;
  ul.innerHTML = TRY.map(([k, l]) => `<li class="${tried.has(k) ? 'done' : ''}"><span class="box">${tried.has(k) ? '✓' : ''}</span><span>${esc(l)}</span></li>`).join('');
  const c = $('#try-count'); if (c) c.textContent = `${[...tried].filter((k) => TRY.some(([x]) => x === k)).length} of ${TRY.length}`;
}

/* ---------------- Demo clock ---------------- */
let raf = 0;
function loop(ts) {
  if (!S.playing) { raf = 0; return; }
  const dt = S.lastTick ? Math.min(.25, (ts - S.lastTick) / 1000) : 0; S.lastTick = ts;
  advanceTo(S.clock + dt * S.speed);
  raf = requestAnimationFrame(loop);
}
let lastRenderMin = -1;
function advanceTo(t) {
  t = clamp(t, CLOCK_MIN, CLOCK_MAX);
  const from = Math.floor(S.clock);
  S.clock = t;
  for (let m = from + 1; m <= Math.floor(t); m++) { const keep = S.clock; S.clock = m; simulateMinute(); S.clock = keep; }
  if (t >= CLOCK_MAX) { S.playing = false; toast('Demo time ends at 12:00. Reset the demo to start again.'); }
  if (Math.floor(S.clock) !== lastRenderMin) { lastRenderMin = Math.floor(S.clock); render(); } else renderClock();
}
function setPlaying(on) {
  S.playing = on; S.lastTick = 0;
  if (on && !raf) raf = requestAnimationFrame(loop);
  renderClock();
}

/* ---------------- Actions ---------------- */
const draft = () => S.drafts[curPage().id];
const touch = () => { const d = draft(); if (d) d.dirty = true; };
const A = {
  back: () => {
    const pg = curPage();
    if (!R.overlay && pg.p === 'editor' && draft()?.dirty) return open({ k: 'discard' });
    back();
  },
  scrim: () => back(),
  tab: (v) => {
    if (R.home) return nav((n) => { n.home = false; n.tab = v; }, 'fade');
    if (R.tab === v) { if (R.paths[v].length > 1) nav((n) => { n.paths[v] = [n.paths[v][0]]; n.overlay = null; }, 'back'); else els.page.scrollTo({ top: 0, behavior: 'smooth' }); return; }
    nav((n) => { n.tab = v; n.overlay = null; }, 'fade');
  },
  play: () => { setPlaying(!S.playing); if (S.playing && S.night) tick('timelapse-started'); },
  speed: () => { S.speed = { 1: 5, 5: 15, 15: 1 }[S.speed]; renderClock(); },
  openOverlay: (v) => {
    const [k, arg] = v.split(':');
    if (k === 'addStep') return open({ k, phase: arg, pick: null });
    open({ k });
  },
  startNight: () => { S.notif = null; renderNotif(); if (R.home) nav((n) => { n.home = false; n.tab = 'tonight'; }, 'fade'); startNight(); },
  toggleEditPresets: () => { S.editPresets = !S.editPresets; render(); },
  preset: (v) => {
    const pr = S.presets.find((x) => x.id === v);
    if (S.editPresets) { if (v === 'boost') return open({ k: 'boost' }); if (v === 'off') return toast('Off has nothing to change'); return open({ k: 'preset', id: v }); }
    if (v === 'boost' && R.tab === 'remote') return runPreset(pr);
    runPreset(pr);
  },
  presetTemp: (v) => { const pr = S.presets.find((x) => x.id === R.overlay.id); const md = MODES[pr.mode]; pr.temp = clamp(pr.temp + Number(v), md.min, md.max); render(); },
  presetDur: (v) => { S.presets.find((x) => x.id === R.overlay.id).dur = Number(v); render(); },
  saveBoost: () => { S.boost.heatMin=R.overlay.draftMin??S.boost.heatMin;toast(`Boost: Turbo, then Heat for ${S.boost.heatMin} min`); back(); },
  setup: (k) => {
    S.setup[k] = true;
    if (k === 'alarmapp') S.settings.alarmApps = ['samsung', 'google'];
    toast(k === 'alarmapp' ? 'Using your clock apps for your alarm' : 'On a phone this opens Android settings. Marked as allowed.');
    render();
  },
  openSleep: (v) => { S.sleepSel = Number(v); tick('sleep'); push({ p: 'sleep' }); },
  sleepRange: (v) => { S.sleepRange = Number(v); render(); },
  sleepSel: (v) => { S.sleepSel = Number(v); tick('sleep'); render(); const c = els.page.querySelectorAll('.card')[1]; if (c) c.scrollIntoView({ behavior: 'smooth', block: 'nearest' }); },
  pickProfile: (v) => { S.tonightProfile = v; back(); toast(`Tonight: ${tonightProfile().name}`); },
  wakeAdj: (v) => { const p = S.night ? S.night.profile : tonightProfile(); S.tonightWake = tod((S.tonightWake ?? tod(wakeFor(p).at)) + Number(v)); render(); },
  wakeSet: (v) => { S.tonightWake = Number(v); render(); },
  wakeClear: () => { S.tonightWake = null; if (S.night) rewriteNight('Back to your alarm or profile. Plan on the BedJet rewritten.'); back(); },
  wakeDone: () => { back(); if (S.night) rewriteNight(`Wake ${hhmm(wakeFor(S.night.profile).at)}. Plan on the BedJet rewritten.`); else if (S.tonightWake != null) toast(`Tonight only: wake at ${hhmm(S.tonightWake)}`); },
  endNight: () => { back(); const epoch = sendEpoch; setTimeout(() => { if (epoch === sendEpoch) send('Night ended. BedJet off.', () => finishNight(true), true); }, 60); },
  feel: (v) => {
    S.nights[0].feel = v;
    if (v === 'right') { back(); toast('Morning check-in saved.'); tick('checkin'); return; }
    tick('checkin');
    const pid = S.profiles.find((p) => p.name === S.nights[0].profile)?.id || S.tonightProfile;
    swapOverlay({ k: 'suggest', feel: v, pid });
  },
  applySuggest: (v) => {
    const p = S.profiles.find((x) => x.id === R.overlay.pid) || tonightProfile();
    const m = p.middle, heaty = m.mode === 'heat' || m.mode === 'ext', dt = v === 'hot' ? -1 : 1;
    if (heaty) { m.temp += dt; m.tempTo += dt; } else if (v === 'hot') m.fanFrom = Math.min(100, m.fanFrom + 10); else { m.temp = Math.min(31, m.temp + 1); m.tempTo = Math.min(31, m.tempTo + 1); }
    back(); toast(`${p.name} updated for future nights. Morning check-in saved.`);
  },
  dismissNotif: () => { S.notif = null; renderNotif(); },
  wakeAct: (k) => {
    S.notif = null; renderNotif();
    if (!S.night) return toast('Preview only — start a night to use these.');
    const n = S.night;
    if (k === 'off') return send('Night ended. BedJet off.', () => finishNight(true), true);
    const add = { snoozeWarm: step('heat', 32, 30, 10), snoozeCool: step('cool', 22, 30, 10), warm30: step('heat', 32, 30, 30), cool30: step('cool', 22, 40, 30) }[k];
    if (k.startsWith('snooze')) { send(`Snoozed: ${stepName(add)} until ${hhmm(Math.round(S.clock) + 10)}`, () => { const a = Math.round(S.clock); n.snooze = { ...add, a, b: a + 10 }; n.wake = Math.max(n.wake, a) + 10; simulateMinute(); }); }
    else { send(`${WAKE_BUTTONS[k]} added after the plan`, () => { n.extras.push(add); simulateMinute(); }); }
  },
  menu: (v, el) => {
    const sr = els.screen.getBoundingClientRect(), r = el.getBoundingClientRect(), sc = sr.width / els.screen.offsetWidth;
    open({ k: 'menu', id: v, x: (r.left - sr.left) / sc, y: (r.top - sr.top) / sc, w: r.width / sc, h: r.height / sc, sw: els.screen.offsetWidth, sh: els.screen.offsetHeight });
  },
  menuPick: (v) => {
    const [a, arg] = v.split('|');
    if (a === 'editProfile') { nav((n) => { n.overlay = null; }, null, true); return A.editProfile(arg); }
    if (a === 'askDeleteById') return swapOverlay({ k: 'deleteProfileById', id: arg });
    back();
    setTimeout(() => A[a](arg), 30);
  },
  skipStep: () => {
    const segs = nightSegs(); const cur = segAt(segs, S.clock); if (!cur) return;
    const i = segs.indexOf(cur); const nx = segs[i + 1]; if (!nx) return toast('This is the last step');
    advanceTo(nx.a + .01); toast(`Skipped to ${stepName(nx)}`);
  },
  stopTracking: () => {
    const rest = nightSegs().filter((x) => x.b > S.clock);
    stopNight();
    if (rest.length) {
      const run = (x) => ({ mode: x.mode === 'wait' ? 'off' : x.mode, temp: x.temp ?? S.bedjet.temp, fan: x.fan ?? S.bedjet.fan, endsAt: x.b });
      S.bedjet = { ...S.bedjet, ...run(rest[0]), then: null, queue: rest.slice(1).map(run) };
    }
    render(); toast('Stopped tracking. The BedJet keeps running what it has.'); },
  remoteMode: (m) => {
    const rm = S.remote; if(S.outOfRange||S.link==='sending')return;
    if (m === 'off') return send('BedJet off', () => { S.bedjet = { ...S.bedjet, mode: 'off', endsAt: null, then: null, queue: null }; stopNight(); });
    const md = MODES[m],target=m==='turbo'?43:clamp(rm.temp,md.min,md.max),fan=rm.fan;
    const d = m === 'turbo' ? 10 : Math.min(rm.runFor,maxDuration(m,target,fan));
    tick('remote');
    send(`${stepName({mode:m,temp:target})} · fan ${fan}% for ${dur(d)}`,()=>{if(S.night)stopNight();Object.assign(rm,{mode:m,temp:target,fan,runFor:d});S.bedjet={mode:m,temp:target,fan,endsAt:S.clock+d,then:null}});
  },
  runFor: (v) => {
    S.remote.runFor = Number(v);
    // Turbo always stops after 10 minutes, whatever run time is chosen.
    const d = S.bedjet.mode === 'turbo' ? Math.min(10, Number(v)) : Number(v);
    if (S.bedjet.mode !== 'off' && !S.night) send(`Runs until ${hhmm(S.clock + d)}`, () => { S.bedjet.endsAt = S.clock + d; }); else render();
  },
  customRun: (v) => { S.remote.runFor = clamp(S.remote.runFor + Number(v), 15, 720); render(); },
  customRunDone: () => { back(); A.runFor(S.remote.runFor); },
  importProfile: () => toast('On a phone this opens a profile file you choose'),
  fav: (v) => { S.profiles.forEach((p) => { p.fav = p.id === v; }); S.tonightProfile = v; render(); toast(`${S.profiles.find((p) => p.id === v).name} is used each night`); },
  useTonight: (v) => { S.tonightProfile = v; render(); toast(`Tonight: ${tonightProfile().name}`); },
  editProfile: (v) => {
    if (!S.drafts[v] || !S.drafts[v].dirty) S.drafts[v] = { p: clone(S.profiles.find((p) => p.id === v)), dirty: false };
    if (R.tab !== 'profiles') nav((n) => { n.tab = 'profiles'; n.paths.profiles = [{ p: 'home' }, { p: 'editor', id: v }]; n.overlay = null; }, 'fwd');
    else push({ p: 'editor', id: v });
  },
  newProfile: (k) => {
    const id = `p${Date.now()}`;
    S.drafts[id] = { p: makeProfile(k, id, { name: `My ${PRESETS[k].name}` }), dirty: true, isNew: true };
    nav((n) => { n.overlay = null; n.paths.profiles.push({ p: 'editor', id }); }, 'fwd', true);
  },
  saveProfile: () => {
    const pg = curPage().p === 'editor' ? curPage() : null; if (!pg) return;
    const d = S.drafts[pg.id]; if (!d.p.name.trim()) return toast('Give the profile a name');
    const i = S.profiles.findIndex((p) => p.id === pg.id);
    if (i >= 0) S.profiles[i] = clone(d.p); else S.profiles.push(clone(d.p));
    delete S.drafts[pg.id];
    toast(`Saved ${d.p.name}${S.night && S.night.profile.id === pg.id ? '. Tonight keeps the plan it started with.' : ''}`);
    if (R.overlay) nav((n) => { n.overlay = null; n.paths.profiles.pop(); }, 'back', true); else back();
  },
  discard: () => { delete S.drafts[curPage().id]; nav((n) => { n.overlay = null; n.paths.profiles.pop(); }, 'back', true); },
  deleteProfileAsk: () => open({ k: 'deleteProfile' }),
  deleteProfile: () => { const id = curPage().id; A._remove(id); nav((n) => { n.overlay = null; n.paths.profiles.pop(); }, 'back', true); },
  deleteProfileById: (id) => { A._remove(id); back(); },
  _remove: (id) => {
    if (S.profiles.length === 1) return toast('Keep at least one profile');
    const name = S.profiles.find((p) => p.id === id)?.name;
    S.profiles = S.profiles.filter((p) => p.id !== id); delete S.drafts[id];
    if (S.tonightProfile === id) S.tonightProfile = S.profiles[0].id;
    if (!S.profiles.some((p) => p.fav)) S.profiles[0].fav = true;
    toast(`Deleted ${name}`);
  },
  moveProfile: (v) => { const [id, d] = v.split(':'); const i = S.profiles.findIndex((p) => p.id === id); const j = i + Number(d); [S.profiles[i], S.profiles[j]] = [S.profiles[j], S.profiles[i]]; render(); },
  dupProfile: (id) => { const p = S.profiles.find((x) => x.id === id); const c = { ...clone(p), id: `p${Date.now()}`, name: `${p.name} copy`, fav: false }; S.profiles.splice(S.profiles.indexOf(p) + 1, 0, c); render(); toast(`Duplicated ${p.name}`); },
  pTime: (v) => { const [k, d] = v.split(':'); draft().p[k] = tod(draft().p[k] + Number(d)); touch(); render(); },
  pToggle: (k) => { draft().p[k] = !draft().p[k]; touch(); render(); },
  pDay: (k) => { const d = draft().p.days; d[k] = d[k] ? 0 : 1; touch(); render(); },
  pSeason: (k) => { draft().p.season = k; touch(); render(); },
  resetLimits: () => { draft().p.limits = { fanMin: 5, fanMax: 100, tMin: 19, tMax: 43 }; touch(); render(); },
  openStep: (v) => { const [phase, i] = v.split(':'); open({ k: 'step', phase, i: Number(i) }); },
  stepMode: (m) => {
    const o = R.overlay, s = draft().p[o.phase][o.i], md = MODES[m];
    s.mode = m;
    if (m === 'turbo') { s.temp = 43; s.fan = 100; if (!draft().p.repeatTurbo) s.dur = Math.min(s.dur, 10); }
    else if (m !== 'wait') s.temp = clamp(s.temp ?? 30, md.min, Math.min(md.max, draft().p.limits.tMax));
    touch(); tick('editstep'); render();
  },
  stepTemp: (v) => { const o = R.overlay, s = draft().p[o.phase][o.i], md = MODES[s.mode]; s.temp = clamp(s.temp + Number(v), md.min, Math.min(md.max, draft().p.limits.tMax)); touch(); tick('editstep'); render(); },
  stepDur: (v) => { const o = R.overlay, s = draft().p[o.phase][o.i]; s.dur = clamp(s.dur + Number(v), 5, s.mode === 'turbo' && !draft().p.repeatTurbo ? 10 : 240); touch(); tick('editstep'); render(); },
  stepDurSet: (v) => { const o = R.overlay; draft().p[o.phase][o.i].dur = Number(v); touch(); tick('editstep'); render(); },
  deleteStep: () => { const o = R.overlay; draft().p[o.phase].splice(o.i, 1); touch(); back(); },
  midMode: (m) => { const mid = draft().p.middle, md = MODES[m]; mid.mode = m; mid.temp = clamp(mid.temp, md.min, md.max); mid.tempTo = clamp(mid.tempTo, md.min, md.max); touch(); tick('editstep'); render(); },
  midSteps: (v) => { const mid = draft().p.middle; mid.steps = clamp(mid.steps + Number(v), 1, 6); touch(); render(); },
  addPhase: (k) => { nav((n) => { n.overlay.phase = k; }, null, true); },
  addPick: (i) => { nav((n) => { n.overlay.pick = Number(i); }, null, true); },
  addStep: () => {
    const o = R.overlay; if (o.pick == null) return;
    const c = [['turbo', 43, 100, 10], ['heat', 32, 40, 30], ['ext', 30, 30, 60], ['cool', 22, 40, 30], ['dry', 28, 40, 30], ['wait', null, 0, 30]][o.pick];
    const arr = draft().p[o.phase]; arr.push(step(...c)); clampToLimits(draft().p); touch(); tick('editstep');
    swapOverlay({ k: 'step', phase: o.phase, i: arr.length - 1 });
  },
  settingsPage: (k) => { if (k === 'sleep') tick('sleep'); push({ p: k }); },
  setBool: (k) => { S.settings[k] = !S.settings[k]; applyTheme.key = null; render(); },
  toggleRange: () => { S.outOfRange = !S.outOfRange; render(); toast(S.outOfRange ? 'The BedJet is out of range' : 'The BedJet is back in range'); },
  slot: (k) => { S.settings.slot = Number(k); render(); toast(`Tonight's plan goes into slot ${k}. Slot ${k}'s old programme was saved.`); },
  toggleAlarmApp: (k) => {
    const st = S.settings, was = alarmCounts();
    st.alarmApps = st.alarmApps.includes(k) ? st.alarmApps.filter((x) => x !== k) : [...st.alarmApps, k];
    S.setup.alarmapp = st.alarmApps.length > 0; render();
    if (S.night && was !== alarmCounts()) rewriteNight('Alarm apps changed. Plan on the BedJet rewritten.');
  },
  alarmFrom: (k) => {
    const was = alarmCounts(); S.settings.alarmFrom = k; render();
    if (S.night && (was || alarmCounts())) rewriteNight(alarmCounts() ? `${ALARM_APPS[k].name} alarm used. Plan on the BedJet rewritten.` : `${ALARM_APPS[k].name} isn’t ticked, so its alarm is ignored.`);
  },
  setAlarm: (v) => {
    S.settings.alarm = v === '' ? null : Number(v); render();
    if (S.night && S.tonightWake == null && S.night.profile.wakeWithAlarm) rewriteNight(v === '' ? 'Alarm removed. Plan on the BedJet uses the profile wake.' : `Alarm moved to ${hhmm(Number(v))}. Plan on the BedJet rewritten.`);
    else toast(v === '' ? 'No alarm set' : `Alarm set for ${hhmm(Number(v))}`);
  },
  autoOn: () => { const a = S.settings.autoStart; a.on = !a.on; render(); if (a.on) toast(`Auto-start ${a.mode === 'fixed' ? `at ${hhmm(a.at)}` : `${dur(a.before)} before your alarm`}. Press ▶ to see it fire.`); },
  autoMode: (k) => { S.settings.autoStart.mode = k; render(); },
  autoTime: (v) => { const a = S.settings.autoStart; if (a.mode === 'fixed') a.at = tod(a.at + Number(v)); else a.before = clamp(a.before + Number(v), 60, 12 * 60); render(); },
  autoCharging: () => { S.settings.autoStart.charging = !S.settings.autoStart.charging; render(); },
  theme: (k) => { S.settings.theme = k; render(); tick('palette'); },
  palette: (k) => { S.settings.palette = k; if (S.settings.theme === 'light') S.settings.theme = 'dark'; render(); tick('palette'); },
  wakeBtn: (k) => {
    const b = S.settings.wakeButtons;
    if (b.includes(k)) S.settings.wakeButtons = b.filter((x) => x !== k);
    else if (b.length >= 3) return toast('Up to three buttons. Remove one first.');
    else b.push(k);
    render();
  },
  previewWake: () => notify({ title: 'Waking you at 07:00', text: 'Heat 30°C · fan 30% until your alarm', acts: S.settings.wakeButtons.map((k) => ({ l: WAKE_BUTTONS[k], a: 'wakeAct', v: k })) }),
  backupNow: () => { S.backups.unshift({ when: `${S.clock >= DAY ? 'Sat 5' : 'Fri 4'} Dec, ${hhmm(S.clock)}`, kind: 'Manual' }); render(); toast('Snapshot saved'); },
  toastOnly: (v) => { if (R.overlay && R.overlay.k === 'menu') back(); toast(v); },
  widget: (k) => {
    tick('widget');
    const run = () => {
      if (k === 'start') { nav((n) => { n.home = false; n.tab = 'tonight'; }, 'fade'); return startNight(); }
      if (k === 'boost') return runPreset({ id: 'boost' });
      if (k === 'off') return runPreset({ id: 'off' });
      return runPreset(S.presets.find((x) => x.id === k));
    };
    if (S.outOfRange) { S.outOfRange = false; toast('Reconnecting…'); render(); setTimeout(run, 900); return; }
    run();
  },
  openApp: () => nav((n) => { n.home = false; }, 'fade'),
};

/* ---------------- Inputs (sliders and text) ---------------- */
const IN = {
  clock: (v, done) => {
    let t = Number(v);
    if (S.night) t = Math.max(t, S.night.bed);
    if (t >= S.clock) advanceTo(t);
    else { S.clock = t; if (S.night) simulateMinute(); render(); }
    if (S.night && done) tick('timelapse-started');
  },
  remoteTemp:(v,done)=>adjustRemote('temp',Number(v),done),
  remoteFan:(v,done)=>adjustRemote('fan',Number(v),done),
  boostMin: (v) => { R.overlay.draftMin = Number(v); const b = $('.boost-v', els.overlay); if (b) b.textContent = `${v} minute${v === '1' ? '' : 's'}`; },
  stepFan: (v, done) => { const o = R.overlay; draft().p[o.phase][o.i].fan = Number(v); touch(); if (done) { tick('editstep'); render(); } },
  midTemp: (v, done) => { draft().p.middle.temp = Number(v); touch(); if (done) render(); },
  midTempTo: (v, done) => { draft().p.middle.tempTo = Number(v); touch(); if (done) render(); },
  midFanFrom: (v, done) => { draft().p.middle.fanFrom = Number(v); touch(); if (done) render(); },
  midFanTo: (v, done) => { draft().p.middle.fanTo = Number(v); touch(); if (done) render(); },
  limFanMax: (v, done) => { const p = draft().p; p.limits.fanMax = Number(v); touch(); if (done) { clampToLimits(p); render(); } },
  limTMax: (v, done) => { const p = draft().p; p.limits.tMax = Number(v); touch(); if (done) { clampToLimits(p); render(); } },
  pName: (v) => { draft().p.name = v; touch(); const h = $('.h-page', els.page); if (h) h.textContent = v || 'New profile'; },
};
function clampToLimits(p) {
  const L = p.limits;
  [...p.start, ...p.wakeUp, ...p.after].forEach((s) => { if (s.mode !== 'wait') s.fan = Math.min(s.fan, L.fanMax); if (s.mode !== 'turbo' && s.temp != null) s.temp = Math.min(s.temp, L.tMax); });
  p.middle.fanFrom = Math.min(p.middle.fanFrom, L.fanMax); p.middle.fanTo = Math.min(p.middle.fanTo, L.fanMax);
  p.middle.temp = Math.min(p.middle.temp, L.tMax); p.middle.tempTo = Math.min(p.middle.tempTo, L.tMax);
}

/* ---------------- Wiring ---------------- */
function wire() {
  document.addEventListener('click', (e) => {
    const el = e.target.closest('[data-a]');
    if (!el || el.disabled) return;
    const fn = A[el.dataset.a] || PANEL[el.dataset.a];
    if (!fn) return;
    e.preventDefault();
    fn(el.dataset.v ?? '', el);
  });
  document.addEventListener('keydown', (e) => {
    if (e.key === 'Escape' && (R.overlay || S.notif)) { e.preventDefault(); if (S.notif) A.dismissNotif(); else back(); }
    if ((e.key === 'Enter' || e.key === ' ') && e.target.matches('[role=button][data-a]')) { e.preventDefault(); e.target.click(); }
  });
  const onInput = (e, done) => {
    const el = e.target; const k = el.dataset && el.dataset.in; if (!k || !IN[k]) return;
    if (el.type === 'range') {
      const w = el.closest('.slider-wrap');
      if(k==='remoteTemp')el.style.setProperty('--fill',heatColour(Number(el.value)));el.setAttribute('aria-valuetext',FMT[el.closest('.slider-wrap')?.dataset.fmt]?.(el.value)??el.value);
      el.style.setProperty('--pct', `${((el.value - el.min) / (el.max - el.min)) * 100}%`);
      if (w) { const v = $('.v', w); if (v) v.textContent = FMT[w.dataset.fmt](el.value); }
    }
    IN[k](el.value, done);
  };
  document.addEventListener('input', (e) => onInput(e, false));
  document.addEventListener('change', (e) => { if (e.target.type === 'range') { S.dragging = false; onInput(e, true); } });
  document.addEventListener('pointerdown', (e) => { if (e.target.matches && e.target.matches('input[type=range]')) S.dragging = true; });
  const up = () => { if (S.dragging) { S.dragging = false; setTimeout(() => render(), 0); } };
  window.addEventListener('pointerup', up); window.addEventListener('pointercancel', up);
  document.addEventListener('focusout', (e) => { if (e.target.matches && e.target.matches('.field')) setTimeout(() => render(), 0); });
  // Fit the phone to the window on desktop.
  const fit = () => {
    const dev = $('.device');
    if (innerWidth <= 760) { dev.style.transform = ''; dev.style.margin = ''; return; }
    const s = Math.min(1, (innerHeight - 40) / 864);
    dev.style.transform = `scale(${s})`;
    dev.style.margin = `${(-864 * (1 - s)) / 2}px ${(-410 * (1 - s)) / 2}px`;
  };
  addEventListener('resize', fit); fit();
}
const PANEL = {
  showHome: () => { if (!R.home) nav((n) => { n.home = true; n.overlay = null; }, 'fade'); closePanel(); },
  reset: () => {
    setPlaying(false); sendEpoch++; S = freshState(); tried = new Set(); storage.set('nocturne-demo-tried', []);
    applyTheme.key = null; lastPageKey = ''; S.toast = null; S.notif = null; renderNotif(); renderTry();
    nav((n) => Object.assign(n, ROOT()), 'fade'); toast('Demo reset'); closePanel();
  },
  openPanel: () => { $('.panel')?.classList.add('as-sheet'); $('.panel-scrim')?.classList.add('show'); },
  closePanel: () => closePanel(),
};
function closePanel() { $('.panel')?.classList.remove('as-sheet'); $('.panel-scrim')?.classList.remove('show'); }

function boot() {
  S = freshState();
  els.screen = $('.screen');
  renderShell();
  R = ROOT();
  const h = (location.hash || '').slice(1).split('/');
  if (['tonight', 'remote', 'profiles', 'settings'].includes(h[0])) R.tab = h[0];
  if (h[0] === 'home') R.home = true;
  if (h[0] === 'settings' && h[1] && PAGES[h[1]]) R.paths.settings.push({ p: h[1] });
  if (h[0] === 'tonight' && h[1] === 'sleep') R.paths.tonight.push({ p: 'sleep' });
  NAV.list = [clone(R)]; NAV.i = 0;
  try { history.replaceState({ demo: 0 }, '', hashOf(R)); } catch { NAV.push = false; }
  wire();
  renderTry();
  render('fade');
  // Stamp
  const st = document.documentElement.dataset;
  const stamp = $('#stamp');
  if (stamp) stamp.textContent = `Based on Nocturne ${st.build} (commit ${st.commit}). Generated ${st.generated}.`;
}
document.addEventListener('DOMContentLoaded', boot);
/* Night simulator. Controls operate on the simulated device. */
const proposed=true;
document.documentElement.classList.toggle('proposed',proposed);
const dayTime=t=>(t>=2*DAY?'Sun ':t>=DAY?'Sat ':'Fri ')+hhmm(t);
const period={start:'First step',middle:'Quiet middle',wakeUp:'Wake-up',after:'After waking',snooze:'Temporary change',extra:'Extra time'};
const radio=(label,act,v,sel)=>'<button class="chip'+(sel?' on':'')+'" data-a="'+act+'" data-v="'+esc(v)+'" aria-pressed="'+!!sel+'">'+esc(label)+'</button>';
const btn=(label,act,v='',cls='tonal')=>'<button class="btn '+cls+'" data-a="'+act+'" data-v="'+esc(v)+'">'+esc(label)+'</button>';
const line=(a,b)=>'<div class="specrow"><span>'+esc(a)+'</span><b>'+esc(b)+'</b></div>';
const sky=(label,title,sub)=>'<header class="sky"><div class="skylabel">'+esc(label)+'</div><h2>'+esc(title)+'</h2><p>'+esc(sub)+'</p></header>';
let expanded=false, lastSeen=null, weekly=[],assignmentDay=4, sceneName='', napMinutes=90,tempMode='cool',tempMinutes=15;
function emit(type,value){if(parent!==window)parent.postMessage({phone:true,type,value},location.origin)}
function observed(){const n=S.night;if(!n||S.outOfRange)return;const s=segAt(nightSegs(),S.clock);if(s)lastSeen={time:Math.floor(S.clock),stage:period[s.phase],wake:n.wake}}
function resetScene(scene){
 sendEpoch++;setPlaying(false);S=freshState();expanded=false;lastSeen=null;sceneName=scene;napMinutes=90;S.clock=DAY+120;S.settings.alarm=scene==='empty'?null:600;S.settings.hcRead=false;S.settings.theme='dark';
 S.profiles=['summer','winter','spring','hot','warmcool'].map((k,i)=>makeProfile(k,'p'+(i+1),{fav:i===0,wake:435,days:Array(7).fill(0)}));
 const order=storage.get('nocturne-review-profile-order');if(Array.isArray(order)){const rank=p=>order.includes(p.id)?order.indexOf(p.id):order.length;S.profiles.sort((a,b)=>rank(a)-rank(b))}
 weekly=Array(7).fill('p1');weekly[5]='p2';S.tonightProfile=(scene==='late'||scene==='empty')&&!proposed?'p2':'p1';Object.keys(S.setup).forEach(k=>S.setup[k]=true);
 NAV.i=0;R=ROOT();NAV.list=[clone(R)];lastPageKey='';applyTheme.key=null;
 if(scene==='running'||scene==='lost'){S.night={profile:clone(tonightProfile()),bed:1350,wake:DAY+600,src:'Samsung Clock alarm',extras:[],notified:false,startAir:S.air};S.clock=scene==='lost'?DAY+118:DAY+120;simulateMinute();observed();if(scene==='lost'){S.reportAt=S.clock;S.outOfRange=true;S.clock=DAY+120;S.tonightWake=615}}
 if(scene==='morning'){S.clock=DAY+620;S.nights[0].date='Sat 5 Dec';S.nights[0].profile='Summer Cool';S.nights[0].wake=DAY+600;S.nights[0].reviewEnd='Standby observed';S.nights[0].events=[['Sat 02:02','Alarm moved to 10:00'],['Sat 02:05','Updated wake confirmed'],['Sat 10:10','Standby observed']];R.paths.tonight.push({p:'sleep'});NAV.list[0]=clone(R)}
 renderNotif();renderToast();render();
}
function bars(segs,idx,active){const phase=segs[idx]?.phase;return '<div class="hbars" role="img" aria-label="'+esc(segs.map((s,j)=>(active&&j===idx?'Active: ':'')+period[s.phase]+' '+hhmm(s.a)+' to '+hhmm(s.b)).join(', '))+'">'+segs.map((s,j)=>'<i class="'+(active&&s.phase===phase?(j===idx?'lit currentStep':'lit'):j===idx?'mark':active?'mutedseg':'')+'" style="flex:'+Math.max(8,s.b-s.a)+';height:'+Math.max(8,Math.min(31,(s.fan||15)*.35))+'px;background:'+modeColor(s.mode,s.temp)+'"></i>').join('')+'</div>'}
const oldSleep=PAGES.sleep,oldProfiles=PAGES.profiles_home,oldRemote=PAGES.remote_home,oldSettings=PAGES.settings_home,oldEditor=PAGES.editor,oldCheck=OVERLAYS.checkin;
function alarmInfo(p,w){if(S.tonightWake!=null)return'Tonight-only wake';if(!p.wakeWithAlarm)return'Fixed profile wake';if(S.settings.alarm==null)return'No phone alarm reported. Using your profile wake.';if(!alarmCounts())return'Clock excluded. Using your profile wake.';return ALARM_APPS[S.settings.alarmFrom].name}
PAGES.tonight_home=()=>{
 const n=S.night,p=n?n.profile:tonightProfile(),w=wakeFor(p),bed=n?n.bed:Math.ceil(S.clock),segs=n?nightSegs():compile(p,bed,w.at),end=planEnd(segs),s=n?segAt(segs,S.clock):null,idx=s?segs.indexOf(s):-1,seen=!!(n&&s&&!S.outOfRange);observed();
 const phase=s?period[s.phase]:'',stageEnd=s?segs.slice(idx).find(x=>x.phase!==s.phase)?.a??end:0, wake=n?n.wake:w.at;
 const source=n?n.src:alarmInfo(p,w);
 const link='<div class="statusline"><span>● &nbsp;'+(S.outOfRange?'Demo · BedJet out of reach':'Demo · Bedroom BedJet')+'</span>'+btn('Remote ›','tab','remote','ghost')+'</div>';
 const top=proposed?sky(n?'Tonight · Night programme':'Wake plan · '+p.name,n?(S.outOfRange?'Connection lost':p.name):dayTime(wake),n?'Wake '+dayTime(wake)+' · '+source:source):'<div class="airblock"><strong>'+temp(S.air)+'</strong><small>Air from the BedJet<br>Room '+temp(S.room)+'</small></div>';
 let title=n?(S.outOfRange?'Connection lost':'Running on BedJet'):'Tonight · '+p.name;
 const brief=n?(s&&!S.outOfRange?stepName(s)+' · '+s.fan+'% fan':'Current stage unknown'):(S.manualProfile?'Tonight-only choice':((proposed&&S.clock>=DAY&&S.clock<DAY+720)?'From Friday’s weekly profile':'From the weekly schedule'));
 const graph='<button class="details-toggle" data-a="expandPlan" aria-expanded="'+expanded+'" aria-label="'+(expanded?'Collapse':'Expand')+' programme details">'+bars(segs,seen?idx:-1,proposed&&seen)+'<div class="graphpair"><span>Start '+hhmm(bed)+'</span><span>'+ (n?'Off '+hhmm(end):'Wake '+hhmm(wake))+' &nbsp; '+(expanded?'⌃':'⌄')+'</span></div></button>';
 const stage=proposed&&n?(seen?'<p class="stagekey"><b>Now · '+esc(phase)+'</b> until '+hhmm(stageEnd)+'</p>':'<p class="stagekey"><b>Current stage unknown</b></p>'+(lastSeen?line('Last report · '+dayTime(lastSeen.time),lastSeen.stage):'')+(s?line('Planned now',phase):'')+(S.outOfRange&&w.at!==wake?line('Requested wake · pending',dayTime(w.at)):'') ):'';
 const detail=expanded?segs.map(x=>line(hhmm(x.a)+'–'+hhmm(x.b),period[x.phase]+' · '+stepName(x))).join(''):'';
 let panel='<section class="card"><div class="appmeta"><b>'+esc(title)+'</b>'+(!n?btn('Change','openOverlay','pickProfile','ghost'):'')+'</div>'+(n&&!proposed?'<h2>'+esc(p.name)+'</h2>':'')+'<p class="captionline">'+esc(brief)+'</p>'+graph+stage+detail+(!proposed&&!n&&S.settings.alarm==null?'<p>No alarm found · using your profile wake</p>':'')+line(n?'Last confirmed wake':'Wake', (proposed?dayTime(wake):hhmm(wake))+' · '+(source.startsWith('No phone alarm')?'Profile fallback':source))+line('After waking','Off at '+(proposed?dayTime(end):hhmm(end)))+(n?'<div class="split">'+btn('Change wake','openOverlay','wake')+btn('End night','openOverlay','endNight','danger')+'</div>':btn('Start night now','startNight','','primary block')+btn('Set tonight-only wake','openOverlay','wake','ghost block'))+'</section>';
 const shortcut='<div class="split">'+btn('Quick nap · '+napMinutes+' min','napStart')+btn('Nap options','openOverlay','nap','ghost')+'</div>';
 const tools=n?'<section class="card">'+btn('Temporary change','openOverlay','temporary')+btn('Next stage','nextStage','','ghost')+btn(S.outOfRange?'Reconnect simulator':'Simulate connection loss','rangeSwitch','','ghost')+'</section>':'';
 return link+top+panel+tools+shortcut+'<div class="h-sec">Quick presets '+btn(S.editPresets?'Done':'Edit','toggleEditPresets','','ghost')+'</div><div class="tiles">'+S.presets.map(presetTile).join('')+'</div><div class="h-sec">Last night</div>'+btn('Night history & morning check-in ›','openSleep','0','tonal block');
};
A.expandPlan=()=>{expanded=!expanded;render()};A.rangeSwitch=()=>{observed();S.outOfRange=!S.outOfRange;render()};
A.napStart=()=>{send('Nap started in simulation',()=>{stopNight();S.bedjet={mode:'cool',temp:22,fan:30,endsAt:S.clock+napMinutes};if(R.overlay)back()})};
OVERLAYS.nap=()=>sheet('<h2>Nap options</h2><div class="chips">'+[30,60,90,120].map(v=>radio(v+' min','napLen',v,v===napMinutes)).join('')+'</div>'+btn('Start nap','napStart','','primary block'));A.napLen=v=>{napMinutes=+v;render()};
OVERLAYS.pickProfile=()=>sheet('<h2>Tonight’s profile</h2>'+S.profiles.map(p=>{const day=proposed?dayTime(wakeFor(p).at):hhmm(p.bed)+' → '+hhmm(p.wake);return '<button class="choice" data-a="pickProfile" data-v="'+p.id+'"><span class="grow"><b>'+esc(p.name)+'</b><br>'+day+(proposed?' · '+esc(alarmInfo(p,wakeFor(p))):'')+'</span></button>'}).join('')+btn('Close','back'));
const pick=A.pickProfile;A.pickProfile=v=>{S.manualProfile=true;pick(v)};
OVERLAYS.temporary=()=>sheet('<h2>Temporary change</h2><p>Resume '+esc(S.night?.profile.name||'the programme')+' afterwards.</p><div class="chips">'+['cool','heat'].map(m=>radio(MODES[m].label,'tempMode',m,m===tempMode)).join('')+'</div><div class="chips">'+[5,15,30,60].map(v=>radio(v+' min','tempLen',v,v===tempMinutes)).join('')+'</div>'+(proposed?line('Return to programme',dayTime(S.clock+tempMinutes)):'')+btn('Review change','openOverlay','confirmTemp','primary block')+btn('Cancel','back','','ghost block'));
OVERLAYS.confirmTemp=()=>dialog('<h2>Run, then resume?</h2>'+line('Temporary setting',MODES[tempMode].label+' · '+tempMinutes+' min')+line('Return to '+(S.night?.profile.name||'programme'),proposed?dayTime(S.clock+tempMinutes):hhmm(S.clock+tempMinutes))+btn('Run, then resume','applyTemp','','primary block')+btn('Cancel','back','','ghost block'));
A.tempMode=v=>{tempMode=v;render()};A.tempLen=v=>{tempMinutes=+v;render()};A.applyTemp=()=>{const n=S.night;if(!n)return;send('Temporary change confirmed in simulation',()=>{if(n!==S.night)return;n.snooze={...step(tempMode,tempMode==='cool'?22:32,35,tempMinutes),a:S.clock,b:S.clock+tempMinutes};simulateMinute();nav(r=>{r.overlay=null},null,true)})};
PAGES.remote_home=()=>{let h=oldRemote();const air=h.indexOf('<div class="card">'),modes=h.indexOf('<div class="h-sec">Mode');if(!proposed&&air>=0&&modes>air)h=h.slice(0,air)+'<p class="small muted">Bedroom BedJet · '+(S.outOfRange?'out of reach':MODES[S.bedjet.mode].label)+'</p>'+h.slice(modes);
 if(!proposed)return h;
 const stepper=(k,label,inc)=>'<div class="split">'+[-inc,inc].map(v=>'<button class="smallbtn" data-a="fine" data-v="'+k+':'+v+'" '+(S.link==='sending'||S.outOfRange||(k==='temp'&&S.remote.mode==='turbo')?'disabled':'')+'>'+label+' '+(v>0?'+':'−')+Math.abs(v)+(k==='temp'?' °C':'%')+'</button>').join('')+'</div>';
 return h.replace('<h1 class="h-page">Remote</h1>',sky('Bedside controls','Remote',S.outOfRange?'Device out of reach':'Bedroom · '+MODES[S.bedjet.mode].label)).replace('<div class="divider"></div>',stepper('temp','Temperature',.5)+'<div class="divider"></div>').replace('<p class="tiny faint" style="margin:4px',stepper('fan','Fan',5)+'<p class="tiny faint" style="margin:4px')};
A.fine=v=>{if(S.link==='sending'||S.outOfRange)return;let [k,d]=v.split(':'),m=MODES[S.remote.mode],value=clamp(S.remote[k]+Number(d),k==='temp'?m.min:5,k==='temp'?m.max:100);IN[k==='temp'?'remoteTemp':'remoteFan'](value,true)};
PAGES.profiles_home=()=>{let h=oldProfiles().replace('Tap a profile to edit it. ★ marks the one used each night.','Hold a profile and drag to change the order.').replace('<div class="card profile-card">','<button class="card navline" data-a="openWeekly">Weekly schedule <span>›</span></button><div class="card profile-card">');return proposed?h.replace('<h1 class="h-page" style="margin:0">Profiles</h1>','<h1 class="h-page" style="margin:0">My profiles</h1>'):h};
A.openWeekly=()=>push({p:'weekly'});PAGES.weekly=()=>topbar('Profiles')+'<h1 class="h-page">Weekly schedule</h1><div class="list">'+DAY_NAMES.map((d,k)=>'<button class="navline" data-a="weekPick" data-v="'+k+'">'+d+'<span>'+esc(S.profiles.find(p=>p.id===weekly[k])?.name||'Default')+' ›</span></button>').join('')+'</div>';
A.weekPick=v=>{assignmentDay=+v;open({k:'weekProfiles'})};OVERLAYS.weekProfiles=()=>sheet('<h2>'+DAY_NAMES[assignmentDay]+'’s profile</h2>'+S.profiles.map(p=>btn(p.name,'assignDay',p.id,'tonal block')).join(''));A.assignDay=v=>{weekly[assignmentDay]=v;if(!S.manualProfile&&!S.night){const day=S.clock>=DAY&&(!proposed||S.clock>=DAY+720)?5:4;S.tonightProfile=weekly[day]}back()};
PAGES.editor=pg=>oldEditor(pg)+(proposed?'<div class="card">'+line('Next scheduled bedtime','Sat '+hhmm(S.drafts[pg.id]?.p.bed||1350))+line('Profile wake','Sun '+hhmm(S.drafts[pg.id]?.p.wake||435))+'</div>':'');
PAGES.settings_home=()=>{let h=oldSettings();if(!proposed)return h;return h.replace('<h1 class="h-page">Settings</h1>',sky('Preferences','Settings','Bedroom, wake rules and appearance'))};
const oldAppearance=PAGES.appearance;
PAGES.appearance=()=>oldAppearance()+'<p class="small muted">'+(S.settings.theme==='light'?'Light · Overcast day palette':'Night palette · '+esc(PALETTES[S.settings.palette].name))+'</p>';
const oldFeel=A.feel;A.feel=v=>{if(proposed)S.nights[0].bedding=S.bedding||'';oldFeel(v)};
OVERLAYS.checkin=()=>{let h=oldCheck();if(!proposed)return h;return h.replace('<div class="stack"', '<div class="kicker">Bedding · optional</div><div class="chips">'+['Skip','Cloud Sheet','Under duvet'].map(v=>radio(v,'bedding',v,(S.bedding||'Skip')===v)).join('')+'</div><div class="stack"')};A.bedding=v=>{S.bedding=v;render()};
PAGES.sleep=()=>{let h=oldSleep();const n=S.nights[S.sleepSel]||S.nights[0];let recap=(proposed?sky('Morning recap',n.reviewEnd==='Report gap'?'Last report received':'Your night',n.date+' · '+n.profile):'')+'<div class="card">'+(proposed?line('End of programme',n.reviewEnd||'No standby evidence recorded')+(n.events||[]).map(([t,e])=>line(t,e)).join('')+line('Bedding',n.bedding&&n.bedding!=='Skip'?n.bedding:'Unspecified'):'')+(S.sleepSel===0?btn('Morning check-in','openOverlay','checkin','tonal block'):'')+'</div>';return h.replace('<h1 class="h-page">Night history</h1>','<h1 class="h-page">Night history</h1>'+recap)};
const originalTab=A.tab;A.tab=v=>{originalTab(v);emit('tab',v)};
function openScreen(v){
 if(v==='morning'){A.simScene('morning');return}
 if(v==='tonight'&&sceneName==='morning'){A.simScene('late');return}
 if(v==='stage'){if(!S.night)resetScene('running');v='tonight'}
 if(['tonight','remote','profiles','settings'].includes(v)){nav(r=>{r.home=false;r.tab=v;r.overlay=null;r.paths[v]=[{p:'home'}]},'fade');return}
 if(v==='home'){PANEL.showHome();return}
 let tab=v==='sleep'?'tonight':'profiles';nav(r=>{r.tab=tab;r.home=false;r.overlay=null;r.paths[tab]=[{p:'home'}]},'fade');
 if(v==='editor')A.editProfile(S.profiles[0].id);else if(v==='weekly'||v==='sleep')push({p:v});
}
window.addEventListener('message',e=>{if(e.origin!==location.origin||e.source!==parent||!e.data?.studio)return;if(e.data.type==='scene')resetScene(e.data.value);if(e.data.type==='navigate')openScreen(e.data.value);if(e.data.type==='nextStage')jumpStage()});
function isNightPalette(){const st=S.settings,minute=tod(S.clock);return st.theme==='dark'||(st.theme==='system'&&matchMedia('(prefers-color-scheme: dark)').matches)||(st.theme==='scheduled'&&(st.nightAt===st.dayAt||((minute-(st.nightAt??1320)+DAY)%DAY<((st.dayAt??420)-(st.nightAt??1320)+DAY)%DAY)))}
PAGES.appearance=()=>{const st=S.settings,night=isNightPalette(),dayPalette=st.dayPalette||'overcast';const swatch=(title,field,current,active,values)=>'<div class="h-sec">'+title+(active?' · In use now':'')+'</div><div class="card swatches">'+values.map(k=>radio(k==='overcast'?'Overcast':PALETTES[k].name,'applyPalette',field+':'+k,k===current)).join('')+'</div>';
 return topbar('Settings')+'<h1 class="h-page">Appearance</h1><div class="chips">'+['system','light','dark','scheduled'].map(k=>radio(k[0].toUpperCase()+k.slice(1),'theme',k,k===st.theme)).join('')+'</div><p class="captionline">'+(night?'Using your night palette.':'Using your day palette. Choose Overcast for a light background.')+'</p>'+(st.theme==='scheduled'?'<div class="card"><label>Night from <input data-schedule="nightAt" type="time" value="'+hhmm(st.nightAt??1320)+'"></label><br><label>Day from <input data-schedule="dayAt" type="time" value="'+hhmm(st.dayAt??420)+'"></label></div>':'')+swatch('Night palette','palette',st.palette,night,Object.keys(PALETTES))+swatch('Day palette','dayPalette',dayPalette,!night,['overcast',...Object.keys(PALETTES)])+'<div class="list">'+setRow('Show °F','Temperatures in Fahrenheit',sw(st.fahrenheit,'setBool','fahrenheit','Show Fahrenheit'))+'</div>'};
A.applyPalette=v=>{const [field,k]=v.split(':');S.settings[field]=k;render()};
document.addEventListener('change',e=>{let k=e.target.dataset.schedule;if(!k||!e.target.value)return;let [h,m]=e.target.value.split(':').map(Number);S.settings[k]=h*60+m;render()});
function arrange(id,to){const from=S.profiles.findIndex(p=>p.id===id);if(from<0||to<0||to>=S.profiles.length||from===to)return;const [p]=S.profiles.splice(from,1);S.profiles.splice(to,0,p);storage.set('nocturne-review-profile-order',S.profiles.map(x=>x.id));render()}
A.moveProfile=v=>{const [id,delta]=v.split(':');arrange(id,S.profiles.findIndex(p=>p.id===id)+Number(delta))};
let drag=null,held=null,longTimer=null,swallowUntil=0;
document.addEventListener('pointerdown',e=>{if(!e.isPrimary)return;const card=e.target.closest('.profile-card'),preset=e.target.closest('[data-a="preset"]');if(!card&&!preset)return;
 held={x:e.clientX,y:e.clientY,pointer:e.pointerId};clearTimeout(longTimer);
 longTimer=setTimeout(()=>{if(!held)return;if(card){drag={id:card.querySelector('[data-a="editProfile"]').dataset.v,pointer:e.pointerId,target:null};card.classList.add('lifted')}else{const id=preset.dataset.v;swallowUntil=Date.now()+1800;if(id==='boost')open({k:'boost'});else if(id!=='off')open({k:'preset',id});else toast('Off has no editable settings')}},500)});
document.addEventListener('pointermove',e=>{if(!held||e.pointerId!==held.pointer)return;if(!drag&&Math.hypot(e.clientX-held.x,e.clientY-held.y)>9){clearTimeout(longTimer);held=null}if(drag){const el=document.elementFromPoint(e.clientX,e.clientY)?.closest('.profile-card');document.querySelector('.dropHere')?.classList.remove('dropHere');if(el){el.classList.add('dropHere');drag.target=el.querySelector('[data-a="editProfile"]').dataset.v}else drag.target=null}});
function release(e,cancel){if(!held||e.pointerId!==held.pointer)return;clearTimeout(longTimer);held=null;if(drag){const d=drag;drag=null;swallowUntil=Date.now()+650;if(!cancel&&d.target)arrange(d.id,S.profiles.findIndex(p=>p.id===d.target));document.querySelectorAll('.lifted,.dropHere').forEach(el=>el.classList.remove('lifted','dropHere'))}}
document.addEventListener('pointerup',e=>release(e,false));document.addEventListener('pointercancel',e=>release(e,true));document.addEventListener('click',e=>{if(Date.now()<swallowUntil){e.preventDefault();e.stopImmediatePropagation();swallowUntil=0}},true);
const settingsList=PAGES.settings_home;PAGES.settings_home=()=>{const h=settingsList();if(!proposed)return h;let tpl=document.createElement('template');tpl.innerHTML=h;let list=tpl.content.querySelector('.list');if(!list)return h;const rows=[...list.children];const frag=document.createDocumentFragment();for(const [name,ids] of [['Bedside',['device','appearance','notifications']],['Night planning',['nightwake','sleep','health']],['App & data',['permissions','backups','about']]]){let title=document.createElement('div');title.className='h-sec';title.textContent=name;frag.append(title);let group=document.createElement('div');group.className='list';ids.forEach(id=>{let row=rows.find(r=>r.dataset.v===id);if(row)group.append(row)});frag.append(group)}list.replaceWith(frag);return tpl.innerHTML};
const profileList=PAGES.profiles_home;PAGES.profiles_home=()=>{let t=document.createElement('template');t.innerHTML=profileList();let cards=t.content.querySelectorAll('.profile-card');cards.forEach((c,i)=>{const id=S.profiles[i].id;c.dataset.pid=id;const d=document.createElement('details');d.innerHTML='<summary>Reorder</summary><div class="chips">'+(i?btn('Move up','moveProfile',id+':-1'):'')+(i+1<cards.length?btn('Move down','moveProfile',id+':1'):'')+'</div>';c.append(d)});return (proposed?sky('Night library','Profiles','Choose a routine or shape your own.'):'')+t.innerHTML};
function jumpStage(){if(!S.night)return;const seq=nightSegs(),s=segAt(seq,S.clock),next=seq.find(x=>x.a>S.clock&&x.phase!==s?.phase);if(next)advanceTo(next.a);else toast('This is the final stage')}
A.nextStage=jumpStage;

/* Single-design Midnight Ink preview. Keep the programme engine shared across all screens. */
const headings={tonight:'Tonight',remote:'Remote',profiles:'Profiles',settings:'Settings'};
function presetIcon(k){
 const paths={ext:'M5 17c-4-4 4-7 1-12m5 12c-4-4 4-7 1-12m2 12h8m-3-3 3 3-3 3',wait:'M8 5v14M16 5v14',turbo:'M13 2 5 13h6l-1 9 9-13h-7z',heat:'M6 20c-6-6 5-8 0-16m6 16c-6-6 5-8 0-16m6 16c-6-6 5-8 0-16',cool:'M12 2v20M3.4 7l17.2 10M3.4 17l17.2-10m-12-3L12 7l3.4-3m-6.8 16L12 17l3.4 3',dry:'M3 7c4-5 9 5 18-1M3 12c4-5 9 5 18-1M3 17c4-5 9 5 18-1',boost:'m3 17 7-7 4 4 7-10m-7 0h7v7',off:'M12 2v9M6.5 5.5a8 8 0 1 0 11 0'};
 return '<svg viewBox="0 0 24 24" aria-hidden="true"><path d="'+paths[k]+'"/></svg>'
}
function pageHeading(title,extra=''){return '<div class="headingRow"><h1>'+esc(title)+'</h1>'+extra+'</div>'}
function metaIcon(k){return '<span class="miniIcon">'+svg(k)+'</span>'}
function connection(){return '<span class="connection"><i class="'+(S.outOfRange?'away':'')+'"></i>Bedroom BedJet · '+(deviceState())+'</span>'}
function smallLink(text,act,val=''){return btn(text,act,val,'ghost subtle')}
function blockHeading(name,right=''){return '<div class="blockHead"><h2>'+esc(name)+'</h2>'+right+'</div>'}
function timeSource(p){if(S.tonightWake!=null)return 'Tonight-only override';if(S.settings.alarm==null)return 'No phone alarm reported';if(!p.wakeWithAlarm)return 'Fixed profile wake';return alarmCounts()?ALARM_APPS[S.settings.alarmFrom].name:'Phone alarm excluded'}
function climate(){
 const offline=S.outOfRange, air=offline?'—':temp(Math.round(S.air*2)/2),room=offline?'—':temp(S.room);
 return '<section class="module climate">'+blockHeading('BedJet status',(R.tab==='remote'?'':smallLink('Remote','tab','remote')))+'<div class="climateVals"><div><small>Air temperature</small><strong>'+air+'</strong></div><div><small>Room temperature</small><strong>'+room+'</strong></div></div><div class="stateFoot"><span class="statusDot"></span>'+esc(offline?'Last report unavailable':S.link==='sending'?'Request pending':MODES[S.bedjet.mode].label+' · '+(S.bedjet.mode==='off'?'Standby':'Fan '+S.bedjet.fan+'%'))+'</div></section>';
}
function presetsView(){return '<section class="module presets">'+blockHeading('Quick presets',smallLink(S.editPresets?'Done':'Edit','toggleEditPresets'))+'<div class="presetGrid">'+S.presets.map(pr=>{let title=pr.id==='boost'?'Boost':pr.id==='off'?'Off':MODES[pr.mode].label;return '<button data-a="preset" data-v="'+esc(pr.id)+'" class="quick q-'+pr.id+'" data-mode="'+esc(pr.mode||pr.id)+'"><i aria-hidden="true">'+presetIcon(pr.mode||pr.id)+'</i><b>'+esc(title)+'</b></button>'}).join('')+'</div></section>'}
function programmeChart(segments, activeIndex = -1) {
 const groups = [];
 for (const [index, step] of segments.entries()) {
   if (step.b <= step.a) continue;
   if (groups.at(-1)?.phase !== step.phase) groups.push({ phase: step.phase, steps: [], duration: 0 });
   const group = groups.at(-1);
   group.steps.push(step);
   group.duration += step.b - step.a;
   if (index === activeIndex) group.active = true;
 }
 if (!groups.length) return '';
 const fan = step => ['wait','off'].includes(step.mode) ? 0 : clamp(Number(step.fan) || 0, 0, 100);
 const caption = step => stepName(step) + ' · ' + fan(step) + '% fan · ' + hhmm(step.a) + '–' + hhmm(step.b);
 const description = groups.map(g => (g.active ? 'Active · ' : '') + period[g.phase] + '. ' + g.steps.map(caption).join(', ')).join('. ');
 const bars = groups.map(g => {
   const steps = g.steps.map(step => '<i data-fan="' + fan(step) + '" title="' + esc(caption(step)) + '" style="flex:' + (step.b-step.a) + ';height:' + fan(step) + '%;background:' + modeColor(step.mode,step.temp) + '"></i>').join('');
   return '<span class="fanStage' + (g.active ? ' active' : '') + '" style="flex:' + g.duration + '">' + steps + '</span>';
 }).join('');
 const legend = groups.map(g => '<span class="' + (g.active ? 'current' : '') + '"><i style="background:' + modeColor(g.steps[0].mode,g.steps[0].temp) + '"></i>' + (g.active ? 'Active · ' : '') + esc(period[g.phase]) + '</span>').join('');
 return '<div class="programmeFigure"><div class="fanCaption" aria-hidden="true">Fan speed</div><div class="fanPlot" role="img" aria-label="' + esc('Fan speed. ' + description) + '"><div class="fanScale" aria-hidden="true"><span>100%</span><span>0%</span></div><div class="fanBars">' + bars + '</div></div><div class="planlegend">' + legend + '</div></div>';
}
function timelineView(p,seq,n,idx) {
 const phaseGraphic = programmeChart(seq, n && !S.outOfRange ? idx : -1);
 const wake=n?n.wake:wakeFor(p).at,start=seq[0]?.a??S.clock,end=planEnd(seq);
 const timing='<div class="planTimes">'+[['Start',start],['Wake',wake],['Off',end]].map(([l,t])=>'<span>'+l+' <b>'+hhmm(t)+'</b></span>').join('')+'</div>';
 const detail=(expanded?'<div class="planDetails">'+line('Profile', (S.manualProfile?'Tonight only':S.clock<DAY+720?'Friday night':'Saturday night')+' · '+p.name)+line(n?'Confirmed wake':'Wake target',dayTime(wake)+' · '+(n?n.src:timeSource(p)))+(n&&wakeFor(p).at!==wake?line('Requested wake',dayTime(wakeFor(p).at)):'')+seq.map(x=>line(hhmm(x.a)+'–'+hhmm(x.b),stepName(x)+(x.fan?' · '+x.fan+'% fan':''))).join('')+'<div class="chips">'+(n?smallLink('Change wake','openOverlay','wake'):smallLink('Change profile','openOverlay','pickProfile')+smallLink('Nap options','openOverlay','nap'))+'</div></div>':'');
 return '<section class="module nightplan"><button class="planToggle" data-a="expandPlan" aria-expanded="'+expanded+'"><span class="planTitle">'+(n&&S.outOfRange?'Planned programme':'Night programme')+'</span><span class="planControl">'+(expanded?'Less':'Details')+'<i class="chevron"></i></span></button><div class="progline">'+metaIcon('list')+'<b>'+esc(p.name)+'</b></div>'+phaseGraphic+timing+detail+'</section>';
}
function recapHero(){const n=S.nights[0];return '<section class="noctHero dawn"><div class="heroContent"><div class="herotag">'+metaIcon('sleep')+' Morning recap</div><h2>'+esc(n.reviewEnd==='Report gap'?'Report gap':n.reviewEnd==='Night ended early'?'Night ended':'Good morning')+'</h2><p>'+esc(n.reviewEnd==='Report gap'?'No standby report was received.':n.profile+' · '+(n.reviewEnd||'Night recorded'))+'</p><div class="heroActions">'+btn(n.feel?'Edit check-in':'Morning check-in','openOverlay','checkin','primary')+btn('View history','openSleep','0','glassBtn')+'</div></div></section>'}
function tonight(){
 const n=S.night,p=n?n.profile:tonightProfile(),w=wakeFor(p),seq=n?nightSegs():compile(p,Math.ceil(S.clock),w.at),idx=n?seq.findIndex(x=>S.clock>=x.a&&S.clock<x.b):-1,cur=seq[idx],wake=n?n.wake:w.at;
 const morning=!n&&(S.morning||sceneName==='morning');observed();
 const label=n?(S.outOfRange?'Device status':'Active stage'):(Math.floor(wake/DAY)===Math.floor(S.clock/DAY)?'Wake this morning':'Wake target');
 const title=n?(S.outOfRange?'Current stage unknown':(period[cur?.phase]||'Awaiting stage')):hhmm(wake);
 const source=timeSource(p);
 const subtitle=n?(S.outOfRange?(lastSeen?'Last report '+dayTime(lastSeen.time)+' · '+lastSeen.stage:'Waiting for a report'):cur?stepName(cur)+' · '+cur.fan+'% fan':'Waiting for a stage report'):source+(source==='No phone alarm reported'||source==='Phone alarm excluded'?'. Using your profile wake at '+hhmm(wake)+'.':'');
 const activeGroupEnd=cur?seq.slice(idx+1).find(x=>x.phase!==cur.phase):null;
 const actions=n?btn('Adjust','openOverlay','temporary','primary')+btn('End night','openOverlay','endNight','glassBtn'):btn('Start night','startNight','','primary')+btn('Change wake','openOverlay','wake','glassBtn');
 const hero='<section class="noctHero"><div class="heroContent"><div class="herotag">'+metaIcon(n?'moon':'clock')+label+'</div><h2 class="'+(!n?'wakeTime':'')+'">'+esc(title)+(!n?' <small>'+['Friday','Saturday','Sunday'][Math.floor(wake/DAY)]+'</small>':'')+'</h2><p>'+esc(subtitle)+'</p>'+(n&&cur&&!S.outOfRange?'<div class="heroOrigin">Until '+hhmm(activeGroupEnd?.a??planEnd(seq))+(activeGroupEnd?' · then '+esc(period[activeGroupEnd.phase]):' · then Off')+'</div>':'')+(!n?'<div class="heroOrigin">'+esc(S.manualProfile?'Tonight only':S.clock<DAY+720?'Friday night':'Saturday night')+' · '+esc(p.name)+'</div>':'')+'<div class="heroActions">'+actions+'</div><div class="heroReadings"><span>Air <b>'+esc(airValue())+'</b></span><span>Room <b>'+esc(currentTemp(S.room))+'</b></span></div></div></section>';
 const day=S.clock>=DAY?'Saturday, 5 December':'Friday, 4 December';
 const main=morning?recapHero():hero;
 const info=morning?'<section class="module">'+blockHeading('Overnight activity')+(S.nights[0].events||[]).map(([t,e])=>line(t,e)).join('')+line('Outcome',S.nights[0].reviewEnd||'Unknown')+'</section>':timelineView(p,seq,n,idx);
 return '<div class="dateLine">'+esc(day)+'<span>·</span>'+hhmm(S.clock)+'</div>'+pageHeading(morning?'Morning':'Tonight',connection())+'<div class="nightGrid"><div class="nightMain">'+main+info+'</div><div class="nightSide">'+presetsView()+'</div></div>';
}
PAGES.tonight_home=tonight;
OVERLAYS.sim=()=>sheet('<h2>Night simulator</h2><p class="small muted">Simulated BedJet 3 · '+dayTime(S.clock)+'.</p><div class="simList">'+(S.night?btn('Advance to next stage','simAdvance','','primary block')+btn('Finish the night','simFinish','','tonal block'):'')+btn(S.outOfRange?'Restore connection':'Lose connection','simRange','','tonal block')+btn(S.settings.alarm==null?'Report a 10:00 alarm':'Report no phone alarm','simAlarm','','tonal block')+btn('Restart at 02:00','simScene','late','tonal block')+btn('Preview a running night','simScene','running','tonal block')+btn('Preview morning recap','simScene','morning','tonal block')+'<a class="btn tonal block" href="https://github.com/Willzy12h/bedjet-android/releases/latest">Download Nocturne for Android</a><a class="btn tonal block" href="https://github.com/Willzy12h/bedjet-android/blob/gallery/README.md">Android screen gallery</a>'+btn(S.refuseNext?'Cancel simulated refusal':'Decline next command','simRefuse','','tonal block')+btn('Preview widgets','simWidget','','tonal block')+btn('Close','back','','ghost block')+'</div>');
function dismissSheet(){nav(r=>{r.overlay=null},null,true)}
A.simScene=v=>{resetScene(v);S.morning=v==='morning';R=ROOT();NAV.list=[clone(R)];NAV.i=0;render()};
A.simRange=()=>{if(!S.outOfRange)S.reportAt=S.clock;observed();S.outOfRange=!S.outOfRange;if(!S.outOfRange&&S.night)simulateMinute();dismissSheet()};
A.simAlarm=()=>{const has=S.settings.alarm!=null;S.settings.alarm=has?null:600;dismissSheet();if(S.night)rewriteNight('Wake updated in the simulator')};
A.simRefuse=()=>{S.refuseNext=!S.refuseNext;dismissSheet()};
A.simWidget=()=>{dismissSheet();PANEL.showHome()};
A.simAdvance=()=>{dismissSheet();if(!S.night)return;const seq=nightSegs(),s=segAt(seq,S.clock),next=seq.find(x=>x.a>S.clock&&x.phase!==s?.phase);if(next)advanceTo(next.a);else A.simFinish()};
A.simFinish=()=>{dismissSheet();if(!S.night)return;if(S.outOfRange){const n=S.night;S.nights.unshift({...clone(S.nights[0]),id:'gap-'+Date.now(),profile:n.profile.name,bed:n.bed,wake:n.wake,feel:null,bedding:'',reviewEnd:'Report gap',events:[[dayTime(lastSeen?.time??S.clock),'Last device report'],[dayTime(n.wake),'Standby unobserved']]});S.clock=Math.max(S.clock,n.wake);S.night=null;S.morning=true;S.notif=null;renderNotif();render();return}advanceTo(planEnd(nightSegs()))};

const fullRemote=PAGES.remote_home,fullProfiles=PAGES.profiles_home,fullSettings=PAGES.settings_home;
function pageTemplate(html){const el=document.createElement('template');el.innerHTML=html;return el.content}
function heatColour(value) {
 const stops=[[19,[85,142,232]],[26,[145,211,255]],[30,[240,178,124]],[34,[255,130,87]],[38,[244,90,64]],[43,[192,32,46]]];
 const v=clamp(value,19,43),i=Math.max(1,stops.findIndex(s=>s[0]>=v)),[a,start]=stops[i-1],[b,end]=stops[i];
 return 'rgb('+start.map((x,j)=>Math.round(x+(end[j]-x)*(v-a)/(b-a))).join(',')+')';
}
// Mirror ProgramStep.longestMinutes for the simulated device report.
const heatHours=[[204,204,204,204,204,204,204,198,102,102,65],[204,204,204,204,204,204,204,198,102,102,65],[204,204,204,204,204,204,204,198,102,102,65],[204,204,204,204,204,204,204,198,102,102,65],[204,204,204,204,204,204,204,198,102,102,65],[204,204,204,204,204,204,198,102,100,68,33],[204,204,204,204,204,204,198,100,68,68,33],[204,204,204,204,204,204,198,100,66,34,33],[204,204,204,204,204,204,196,68,66,34,33],[204,204,204,204,204,204,196,68,66,17,17],[204,204,204,204,204,196,68,68,66,17,17],[204,204,204,204,204,68,68,66,33,17,17],[204,204,204,204,196,68,68,66,33,17,17],[204,204,204,204,196,68,68,66,33,17,17],[204,204,204,204,68,68,68,66,33,17,17],[204,204,204,204,68,68,68,66,33,17,17],[204,204,204,204,68,68,68,66,33,17,17],[204,204,204,204,68,68,68,66,33,17,17],[204,204,204,204,68,68,68,66,33,17,17],[204,204,204,204,68,68,68,66,33,17,17]];
function maxDuration(mode=S.remote.mode,target=S.remote.temp,fan=S.remote.fan){
 if(mode==='turbo')return 10;
 if(mode!=='heat'||target<30)return 719;
 const offset=Math.round(target*2)-60,pair=heatHours[clamp(Math.round(fan/5)-1,0,19)][Math.min(10,Math.floor(offset/2))];
 return Math.min(719,60*(offset%2?pair&15:pair>>4));
}
function adjustRemote(key,v,done){
 if(!done||S.night||S.outOfRange||S.link==='sending')return;
 const r=S.remote;const apply=()=>{r[key]=v;r.runFor=Math.min(r.runFor,maxDuration());if(S.bedjet.mode!=='off'){S.bedjet[key]=v;S.bedjet.endsAt=Math.min(S.bedjet.endsAt,S.clock+maxDuration())}};
 if(S.bedjet.mode==='off'){apply();render();return}
 send(key==='temp'?'Target '+temp(v):'Fan '+v+'%',apply);
}
function deviceState(){return S.outOfRange?'Out of reach':S.link==='sending'?'Sending…':S.bedjet.mode==='off'?'Standby':MODES[S.bedjet.mode].label}
function currentTemp(v){return S.outOfRange?'Unavailable':temp(v)}
function airValue(){return currentTemp(Math.round(S.air*2)/2)}
function deviceStrip(){
 return '<button class="deviceStrip" data-a="openOverlay" data-v="deviceReport" aria-label="Device details, '+esc(deviceState())+'"><span>Bedroom BedJet</span><b>'+esc(deviceState())+'</b><span class="stripAir">Air '+esc(airValue())+'</span><i class="chevron" aria-hidden="true"></i></button>';
}
OVERLAYS.deviceReport=()=>sheet('<h2>BedJet report</h2>'+line('Device','Bedroom BedJet')+line('Status',deviceState())+line('Air',airValue())+line('Room',currentTemp(S.room))+line('Reported target',S.outOfRange||S.bedjet.mode==='off'?'Unavailable':temp(S.bedjet.temp))+line('Fan',S.outOfRange?'Unavailable':S.bedjet.mode==='off'?'Off':S.bedjet.fan+'%')+line('Last report',dayTime(S.outOfRange?S.reportAt??S.clock:S.clock))+btn('Off','reportOff','','tonal block')+btn('Close','back','','tonal block'));
A.reportOff=()=>{dismissSheet();A.remoteMode('off')};
function durationLabel(m){return m%60===0?m/60+' h':m<60?m+' min':Math.floor(m/60)+' h '+m%60+' min'}
const boostSummary=()=>S.boost.heatMin?'Turbo 10 min, then Heat '+S.boost.heatMin+' min at '+temp(S.boost.temp):'Turbo 10 min, then Off';
function modeIcon(m){return '<span class="modeIcon icon-'+m+'">'+presetIcon(m)+'</span>'}
function modeButtons(){
 return '<div class="modeSet">'+['turbo','heat','ext','cool','dry','off'].map(m=>{
 const confirmed=!S.outOfRange&&S.bedjet.mode===m;
 return '<button class="runMode '+(confirmed?'selected':'')+'" aria-pressed="'+confirmed+'" data-a="remoteMode" data-mode="'+m+'" data-v="'+m+'">'+modeIcon(m)+'<span>'+esc(MODES[m].label)+'</span></button>'
 }).join('')+'</div>'
}
function remoteAdjust(key,label,val,min,max,step,fmt){
 const tempControl=fmt==='temp',fixed=min===max;
 const actionKey=tempControl?'temp':'fan',unit=tempControl?(S.settings.fahrenheit?'°F':'°C'):'%';
 const inc=tempControl&&S.settings.fahrenheit?'0.9':step;
 const lock=S.outOfRange||S.link==='sending'||!!S.night;
 const result=fixed?'<div class="fixedTarget"><span>'+label+'</span><strong>'+temp(val)+'</strong></div><div class="fixedTrack"></div><p class="fineMeta">Fixed in Turbo</p>':slider(key,label,val,min,max,step,fmt,{fill:tempControl?heatColour(val):'var(--accent)',disabled:lock,ends:[FMT[fmt](min),FMT[fmt](max)]});
 return '<div class="adjustGroup">'+result+(fixed?'':'<div class="fineButtons">'+[-1,1].map(sign=>'<button class="smallbtn" '+(lock||(sign<0?val<=min:val>=max)?'disabled':'')+' aria-label="'+(sign<0?'Decrease ':'Increase ')+label+' by '+inc+' '+unit+'" data-a="fine" data-v="'+actionKey+':'+(sign*step)+'">'+(sign<0?'−':'+')+inc+' '+unit+'</button>').join('')+'</div>')+'</div>';
}
PAGES.remote_home=()=>{
 if(!S.night&&S.bedjet.mode!=='off'&&S.bedjet.mode!==S.remote.mode)Object.assign(S.remote,{mode:S.bedjet.mode,temp:S.bedjet.temp,fan:S.bedjet.fan,runFor:Math.max(1,Math.ceil(S.bedjet.endsAt-S.clock))});
 const r=S.remote,md=MODES[r.mode],max=maxDuration(),sel=r.mode==='turbo'?10:Math.min(r.runFor,max),times=[...new Set([...([15,30,45,60,120,240,480].filter(m=>m<=max)),max])];
 const boost='<div class="boostSummary">'+modeIcon('boost')+'<div><b>Boost</b><small>'+esc(boostSummary())+'</small></div>'+smallLink('Details','openOverlay','boostDetails')+'</div>';
 const modes='<section class="module">'+blockHeading('Operating mode')+modeButtons()+boost+'</section>';
 const controls='<section class="module">'+blockHeading('Fine adjustments')+(S.night?'<p class="controlHint">A night is running. '+smallLink('Temporary change','openOverlay','temporary')+'</p>':'')+remoteAdjust('remoteTemp','Target temperature',r.mode==='turbo'?43:r.temp,md.min,md.max,.5,'temp')+remoteAdjust('remoteFan','Fan',r.fan,5,100,5,'fan')+'</section>';
 const duration='<section class="module">'+blockHeading('Run duration')+'<div class="durationValue">'+durationLabel(sel)+'</div><div class="chips timerChoices">'+times.map(m=>radio((m===max?'Max · ':'')+durationLabel(m),'runFor',m,m===sel)).join('')+btn('Custom','customDuration','','tonal')+'</div></section>';
 return pageHeading('Remote')+deviceStrip()+'<div class="remoteGrid"><div class="nightMain">'+modes+controls+'</div><div class="nightSide">'+duration+'</div></div>';
};
OVERLAYS.boostDetails=()=>sheet('<h2>Boost</h2><p>'+esc(boostSummary())+'</p>'+line('First','Turbo · '+temp(43)+' · 10 min')+line('Then',S.boost.heatMin?'Heat · '+temp(S.boost.temp)+' · '+S.boost.heatMin+' min':'Off')+btn('Start Boost','startBoost','','primary block')+btn('Edit Boost','openOverlay','boost','tonal block')+btn('Close','back','','ghost block'));
A.startBoost=()=>{dismissSheet();if(S.night)open({k:'leaveNight',kind:'preset',value:'boost'});else runPreset(S.presets.find(p=>p.id==='boost'))};
function durationResult(d){
 if(d.tab==='finish'){
  if(!/^\d\d:\d\d$/.test(d.end))return null;
  const [h,m]=d.end.split(':').map(Number);
  return (h*60+m-tod(Math.floor(S.clock))+DAY)%DAY;
 }
 if(!/^\d{1,2}$/.test(d.hours)||!/^\d{1,2}$/.test(d.minutes)||Number(d.minutes)>59)return null;
 return Number(d.hours)*60+Number(d.minutes);
}
function finishLabel(minutes){
 const t=Math.floor(S.clock)+minutes;return ['Friday','Saturday','Sunday'][Math.floor(t/DAY)]+' at '+hhmm(t);
}
let durationDraft;
A.customDuration=()=>{
 const total=S.remote.mode==='turbo'?10:Math.min(S.remote.runFor,maxDuration());
 durationDraft={tab:'length',hours:String(Math.floor(total/60)),minutes:String(total%60).padStart(2,'0'),end:hhmm(S.clock+total)};
 open({k:'manualDuration'});
};
function durationFeedback(d){
 const total=durationResult(d),max=maxDuration();
 return {ok:total!=null&&total>=1&&total<=max,text:total==null?'Enter hours and minutes.':total<1||total>max?'Choose 1 min to '+durationLabel(max)+'.':'Finishes '+finishLabel(total)+' · '+durationLabel(total)};
}
OVERLAYS.manualDuration=()=>{
 const d=durationDraft;if(!d)return sheet('<h2>Custom duration</h2>'+btn('Close','back'));
 const status=durationFeedback(d);
 return sheet('<h2>Custom duration</h2><div class="chips">'+radio('Duration','durationTab','length',d.tab==='length')+radio('Finish at','durationTab','finish',d.tab==='finish')+'</div><div class="durationFields">'+(d.tab==='finish'?'<label>Finish at<input type="time" data-duration="end" value="'+esc(d.end)+'"></label>':['hours','minutes'].map(k=>'<label>'+k[0].toUpperCase()+k.slice(1)+'<input inputmode="numeric" type="text" maxlength="2" data-duration="'+k+'" value="'+esc(d[k])+'"></label>').join(''))+'</div><p id="durationFeedback" aria-live="polite">'+esc(status.text)+'</p><div class="btn-row"><button class="btn tonal" data-a="back">Cancel</button><button class="btn primary" data-a="applyDuration" '+(status.ok?'':'disabled')+'>Apply</button></div>')
};
A.durationTab=k=>{
 const d=durationDraft,total=durationResult(d);
 if(total!=null){d.end=hhmm(S.clock+total);d.hours=String(Math.floor(total/60));d.minutes=String(total%60).padStart(2,'0')}
 d.tab=k;render();
};
document.addEventListener('input',e=>{
 const k=e.target.dataset.duration;if(!k||!durationDraft)return;
 durationDraft[k]=e.target.value;
 const result=durationFeedback(durationDraft);document.querySelector('#durationFeedback').textContent=result.text;document.querySelector('[data-a="applyDuration"]').disabled=!result.ok;
});
A.applyDuration=()=>{const d=durationDraft;if(!d||!durationFeedback(d).ok)return;const n=durationResult(d);dismissSheet();A.runFor(n)};
A.runFor=v=>{
 const m=Number(v);if(!Number.isInteger(m)||m<1||m>maxDuration())return;
 if(S.night)return toast('Use Temporary change during the night.');
 if(S.bedjet.mode==='off'){S.remote.runFor=m;render();return}
 send('Runs until '+hhmm(S.clock+m),()=>{S.remote.runFor=m;S.bedjet.endsAt=S.clock+m});
};
const setMode=A.remoteMode;
OVERLAYS.leaveNight=o=>dialog('<h2>End the night programme?</h2><p>Starting '+esc(o.value==='boost'?'Boost':MODES[o.value]?.label||o.value)+' replaces the running programme.</p>'+btn('Keep night running','back','','tonal block')+btn('End night and start','replaceNight','','primary block'));
A.replaceNight=()=>{const {kind,value}=R.overlay;dismissSheet();if(kind==='mode')setMode(value);else runPreset(S.presets.find(p=>p.id===value))};
A.remoteMode=m=>{
 if(S.outOfRange||S.link==='sending')return toast(S.outOfRange?'BedJet out of reach.':'A request is pending.');
 if(S.night&&m!=='off')return open({k:'leaveNight',kind:'mode',value:m});
 setMode(m);
};
const activatePreset=A.preset;
A.preset=id=>{if(!S.editPresets&&S.night&&id!=='off')return open({k:'leaveNight',kind:'preset',value:id});activatePreset(id)};

PAGES.profiles_home=()=>{
 const frag=pageTemplate(fullProfiles()),actions=frag.querySelector('.row.between>.row'),cards=[...frag.querySelectorAll('.profile-card')];
 for(const card of cards){
   const profile=S.profiles.find(p=>p.id===card.dataset.pid);
   if(profile)card.style.setProperty('--profile-accent',modeColor(profile.middle.mode,profile.middle.temp));
 }
 const week='<button class="scheduleLink" data-a="openWeekly">'+metaIcon('clock')+'<span><b>Weekly schedule</b><small>Choose a profile for each night</small></span><strong>›</strong></button>';
 return pageHeading('Profiles',actions?.outerHTML||'')+week+'<div class="blockHead"><h2>Saved profiles</h2></div><div class="profileGrid">'+cards.map(c=>c.outerHTML).join('')+'</div>';
};
PAGES.settings_home=()=>{
 const frag=pageTemplate(fullSettings());return pageHeading('Settings')+'<div class="settingsGrid">'+[...frag.querySelectorAll('.h-sec')].filter(h=>h.nextElementSibling?.matches('.list')).map(h=>'<section>'+blockHeading(h.textContent)+h.nextElementSibling.outerHTML+'</section>').join('')+'</div>'
};

const sleepWithTracker=PAGES.sleep;
PAGES.sleep=()=>{
 if(S.settings.hcRead)return sleepWithTracker();
 const n=S.nights[S.sleepSel]||S.nights[0],rows=S.nights.slice(0,14).map((r,i)=>'<button class="listrow" data-a="sleepSel" data-v="'+i+'"><span class="grow"><b>'+esc(r.date)+'</b><br><small>'+esc(r.profile)+'</small></span>'+esc(hhmm(r.bed)+'–'+hhmm(r.wake))+'</button>').join('');
 return topbar(R.tab==='settings'?'Settings':'Tonight')+pageHeading('Night history')+'<section class="module">'+blockHeading(n.date)+line('Profile',n.profile)+line('Programme start',hhmm(n.bed))+line('Wake',hhmm(n.wake))+line('End of programme',n.reviewEnd||'No standby report recorded')+(n.events||[]).map(([t,e])=>line(t,e)).join('')+line('Bedding',n.bedding&&n.bedding!=='Skip'?n.bedding:'Unspecified')+(n.feel?line('Check-in',({right:'Just right',hot:'Too hot',cold:'Too cold'})[n.feel]||n.feel):'')+(S.sleepSel===0?btn('Morning check-in','openOverlay','checkin','tonal block'):'')+'</section><div class="h-sec">Recent nights</div><div class="list">'+rows+'</div>'
};
document.addEventListener('DOMContentLoaded',()=>{
 const entry = clone(R);
 resetScene('late');
 R = entry;
 NAV.list = [clone(entry)];
 render();
 emit('ready');
});

})();
