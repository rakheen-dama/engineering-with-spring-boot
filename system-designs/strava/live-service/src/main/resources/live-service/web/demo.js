// The demo page of episode 8b. Ben polls live-service through the gateway every 2 s (as often as a ride's points
// come) and draws the same points on two canvases. The playback is the Java one of the phone module
// (viewer/LatestPlayback, viewer/BufferedPlayback) again, in the browser. The buttons press those of Ada's phone, the
// stand-in on port 8304.
const PHONE = `http://${location.hostname}:8304/phones/ada`;
const POLL_MS = 2000;
const METRES_PER_DEGREE = 111195;
const $ = id => document.getElementById(id);

let points = [];            // what Ben has, in the order of time
let cursor = null;          // { activity, since }
let delayMs = 10000;
let online = true;
let camera = null;

const api = (path, as, method = 'GET', body) => fetch(path, {
  method, headers: { 'X-Athlete-Id': as, ...(body && { 'Content-Type': 'application/json' }) },
  body: body && JSON.stringify(body),
});

// ── the two ways to say where Ada is ───────────────────────────────

const latest = () => points.at(-1);

function buffered(now) {
  const shown = now - delayMs;
  const after = points.findIndex(p => p.at > shown);
  if (after === 0) return null;
  if (after === -1) return points.at(-1);
  const [a, b] = [points[after - 1], points[after]];
  const part = (shown - a.at) / (b.at - a.at);
  return { x: a.x + part * (b.x - a.x), y: a.y + part * (b.y - a.y), at: shown };
}

// ── drawing ────────────────────────────────────────────────────────

const screens = [
  { canvas: $('latest'), stats: $('latest-stats'), where: latest },
  { canvas: $('buffered'), stats: $('buffered-stats'), where: buffered },
];

function draw(frameTime) {
  const now = Date.now();
  for (const s of screens) {
    const at = s.where(now);
    const g = s.canvas.getContext('2d');
    g.clearRect(0, 0, 900, 600);
    if (at) {
      follow(at);
      path(g, points.filter(p => p.at <= at.at).concat(at));
      const { x, y } = onScreen(at);
      g.fillStyle = '#d9542b';
      g.beginPath();
      g.arc(x, y, 11, 0, 7);
      g.fill();
      const moved = !s.last || Math.hypot(at.x - s.last.x, at.y - s.last.y) > 0.01;
      if (moved) s.movedAt = frameTime;
      s.stats.textContent = `still for ${((frameTime - s.movedAt) / 1000).toFixed(1)} s`;
      s.last = at;
    }
  }
  requestAnimationFrame(draw);
}

// One camera for both, so they can be compared: it stays put until Ada nears an edge.
function follow(at) {
  if (!camera || Math.abs(at.x - camera.x) > 110 || Math.abs(at.y - camera.y) > 70) camera = { x: at.x, y: at.y };
}

const onScreen = p => ({ x: 450 + (p.x - camera.x) * 3, y: 300 - (p.y - camera.y) * 3 });

function path(g, route) {
  g.strokeStyle = '#2f6f5e';
  g.lineWidth = 5;
  g.lineJoin = g.lineCap = 'round';
  g.beginPath();
  route.forEach(p => { const { x, y } = onScreen(p); g.lineTo(x, y); });
  g.stroke();
}

// ── Ben polls ──────────────────────────────────────────────────────

async function poll() {
  const query = cursor ? `?activity=${cursor.activity}&since=${cursor.since}` : '';
  const response = await api(`/v1/athletes/ada/live${query}`, 'ben').catch(() => null);
  if (!response?.ok) return;
  const live = await response.json();
  if (cursor?.activity !== live.activityId) { points = []; camera = null; }
  cursor = { activity: live.activityId, since: live.next };
  for (const p of live.points) {
    points.push({ x: p.lon * METRES_PER_DEGREE * Math.cos(p.lat * Math.PI / 180), y: p.lat * METRES_PER_DEGREE,
      at: Date.parse(p.at) });
  }
  points.sort((a, b) => a.at - b.at);
}

// ── Ada's phone ────────────────────────────────────────────────────

const km = metres => `${(metres / 1000).toFixed(2)} km`;
const clock = s => `${Math.floor(s / 60)}:${String(s % 60).padStart(2, '0')}`;

async function phone(button) {
  const response = await fetch(PHONE + (button ? `/${button}` : ''), { method: button ? 'POST' : 'GET' })
    .catch(() => null);
  if (!response) { $('status').textContent = 'The phone service on port 8304 does not answer.'; return; }
  const screen = await response.json();
  if (!response.ok) { $('status').textContent = screen.detail; return; }
  const recording = screen.recording !== null;
  online = screen.online;
  if (recording) {
    $('distance').textContent = km(screen.distanceMeters);
    $('time').textContent = clock(screen.movingSeconds);
    $('points').textContent = screen.points;
  }
  $('requests').textContent = screen.requests;
  $('status').textContent = (recording ? { STARTED: 'Recording', PAUSED: 'Paused' }[screen.state] : 'Not recording')
    + (online ? '.' : ', without a network.')
    + (screen.unsaved ? ` ${screen.unsaved} finished on the phone, waiting to be saved.` : '');
  $('start').disabled = recording;
  for (const id of ['stop', 'crash']) $(id).disabled = !recording;
  $('pause').disabled = screen.state !== 'STARTED';
  $('resume').disabled = screen.state !== 'PAUSED';
  $('network').textContent = online ? 'Cut the network' : 'Restore the network';
}

async function feed() {
  const response = await api('/v1/feed?mode=FRIENDS&size=5', 'ben').catch(() => null);
  if (!response?.ok) return;
  const { activities } = await response.json();
  if (activities.length) {
    $('feed').replaceChildren(...activities.map(a => Object.assign(document.createElement('li'), {
      textContent: `${new Date(a.endedAt).toLocaleTimeString()}: a ${a.type.toLowerCase()} of `
        + `${km(a.distanceMeters)} in ${clock(a.movingSeconds)}` })));
  }
}

for (const button of ['pause', 'resume', 'crash', 'stop']) $(button).onclick = () => phone(button);
$('start').onclick = () => phone('start?type=RIDE&share=true');
$('network').onclick = () => phone(`network?online=${!online}`);
$('delay').oninput = e => { delayMs = e.target.value * 1000; $('delay-label').textContent = e.target.value; };

await Promise.all([api('/v1/athletes/ada', 'ada', 'PUT', { country: 'ZA' }),
  api('/v1/athletes/ben', 'ben', 'PUT', { country: 'ZA' })]);
await Promise.all([api('/v1/friendships/ada/ben', 'ada', 'PUT'), api('/v1/friendships/ben/ada', 'ben', 'PUT')]);
setInterval(poll, POLL_MS);
setInterval(() => phone(), 1000);
setInterval(feed, 3000);
requestAnimationFrame(draw);
