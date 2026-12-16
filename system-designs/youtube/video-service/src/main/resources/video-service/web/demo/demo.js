// The demo page: uploads with the API's presigned parts (the bytes go straight to storage, not through the gateway),
// polls the video until it is READY, then plays its multivariant playlist from the edge with hls.js.
const $ = (id) => document.getElementById(id);

async function api(method, path, body) {
  const response = await fetch(path, {
    method,
    headers: body ? { 'Content-Type': 'application/json' } : {},
    body: body ? JSON.stringify(body) : undefined,
  });
  const text = await response.text();
  if (!response.ok) throw new Error(`${method} ${path}: ${response.status} ${text}`);
  return text ? JSON.parse(text) : null;
}

async function upload(title, file) {
  const contentType = file.type || 'application/octet-stream';
  const created = await api('POST', '/videos', { title, sizeBytes: file.size, contentType });
  const { id, upload } = created;
  location.hash = id;
  $('progress').hidden = false;
  if (upload.mode === 'single-put') {
    $('upload-status').textContent = 'Uploading in one request…';
    const put = await fetch(upload.url, { method: 'PUT', headers: { 'Content-Type': contentType }, body: file });
    if (!put.ok) throw new Error(`PUT: ${put.status}`);
    $('progress').value = 1;
    return id;
  }
  let sent = 0;
  for (const part of upload.missing) {
    const start = (part.partNumber - 1) * upload.partSize;
    const blob = file.slice(start, Math.min(start + upload.partSize, file.size));
    $('upload-status').textContent = `Part ${part.partNumber} of ${upload.partCount}…`;
    const put = await fetch(part.url, { method: 'PUT', body: blob });
    if (!put.ok) throw new Error(`part ${part.partNumber}: ${put.status}`);
    // The server checks the ETag against storage before it records the part.
    await api('PUT', `/videos/${id}/upload/parts/${part.partNumber}`, { etag: put.headers.get('ETag') });
    sent += blob.size;
    $('progress').value = sent / file.size;
  }
  await api('POST', `/videos/${id}/upload/complete`);
  return id;
}

// This design has no users: the browser keeps a random viewer id (episode 9's X-Viewer-Id).
const viewer = localStorage.getItem('ewsb-viewer') || (() => {
  const id = 'browser-' + Math.random().toString(36).slice(2, 10);
  localStorage.setItem('ewsb-viewer', id);
  return id;
})();

async function progress(method, path, body) {
  const response = await fetch(path, {
    method,
    headers: { 'Content-Type': 'application/json', 'X-Viewer-Id': viewer },
    body: body ? JSON.stringify(body) : undefined,
  });
  return response.ok ? response.json() : null;
}

// Resume where this viewer left off, then report the position every 5 s while playing (numbered within the viewing).
async function resumeAndReport(id) {
  const viewing = await progress('POST', `/me/progress/${id}/sessions`);
  if (!viewing) return;
  const element = $('player');
  element.addEventListener('loadedmetadata', () => {
    if (viewing.positionSeconds > 0 && viewing.positionSeconds < element.duration - 2) {
      element.currentTime = viewing.positionSeconds;
      $('resumed').textContent = `${viewing.positionSeconds.toFixed(0)} s (viewer ${viewer})`;
    }
  }, { once: true });
  let seq = 0;
  setInterval(() => {
    if (!element.paused) {
      progress('PUT', `/me/progress/${id}`, { session: viewing.session, seq: ++seq, positionSeconds: element.currentTime });
    }
  }, 5000);
}

async function watch(id) {
  $('watch').hidden = false;
  for (;;) {
    const video = await api('GET', `/videos/${id}`);
    $('video-status').textContent = `${video.title}: ${video.status}`;
    if (video.status === 'READY') {
      resumeAndReport(id);
      return play(video.playback);
    }
    if (['FAILED', 'ABANDONED'].includes(video.status)) return;
    await new Promise((r) => setTimeout(r, 1000));
  }
}

function play(playback) {
  const element = $('player');
  if (!playback.masterUrl) {          // not the abr output: a single stream
    element.src = playback.variants[0].url;
    $('master').textContent = element.src;
    return;
  }
  $('master').textContent = playback.masterUrl;
  if (!Hls.isSupported()) {           // Safari plays HLS natively
    element.src = playback.masterUrl;
    return;
  }
  const hls = new Hls();
  hls.loadSource(playback.masterUrl);
  hls.attachMedia(element);
  hls.on(Hls.Events.LEVEL_SWITCHED, (_, { level }) => {
    const l = hls.levels[level];
    $('rung').textContent = `${l.height}p (${Math.round(l.bitrate / 1000)} kbit/s)`;
  });
  setInterval(() => {
    $('bandwidth').textContent = `${Math.round(hls.bandwidthEstimate / 1000)} kbit/s`;
    const b = element.buffered;
    const ahead = b.length ? b.end(b.length - 1) - element.currentTime : 0;
    $('buffer').textContent = `${ahead.toFixed(1)} s`;
  }, 500);
}

$('form').addEventListener('submit', async (event) => {
  event.preventDefault();
  const form = event.target;
  form.querySelector('button').disabled = true;
  try {
    const id = await upload(form.title.value, form.file.files[0]);
    $('upload-status').textContent = 'Uploaded. Storage tells processing-service; the workflow takes it from here.';
    await watch(id);
  } catch (e) {
    $('upload-status').textContent = e.message;
  } finally {
    form.querySelector('button').disabled = false;
  }
});

if (location.hash.length > 1) {
  watch(location.hash.slice(1)).catch((e) => { $('video-status').textContent = e.message; });
}
