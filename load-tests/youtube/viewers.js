// Episode 8: VIEWERS people watching one video at once, each from its start: its playback URLs (from video-service),
// the multivariant playlist, the top rung's playlist and every segment. Counts the requests that reached the origin
// (object storage): every one when streaming from the origin; through the edge, the ones it didn't answer from its
// cache (X-Cache-Status other than HIT).
//   k6 run -e VIDEO=<id> -e VIEWERS=50 viewers.js
import http from 'k6/http';
import { Counter } from 'k6/metrics';

const GATEWAY = __ENV.GATEWAY || 'http://localhost:8800';
const origin = new Counter('origin_requests');
const media = new Counter('media_requests');

export const options = {
  scenarios: {
    viewers: { executor: 'per-vu-iterations', vus: Number(__ENV.VIEWERS || 10), iterations: 1, maxDuration: '5m' },
  },
};

function fetch(url) {
  const res = http.get(url);
  media.add(1);
  if (res.headers['X-Cache-Status'] !== 'HIT') origin.add(1);
  return res;
}

export default function () {
  const playback = http.get(`${GATEWAY}/videos/${__ENV.VIDEO}`).json('playback');
  const master = fetch(playback.masterUrl).body;
  const top = master.split('\n').find((line) => line && !line.startsWith('#'));
  const playlistUrl = playback.masterUrl.replace('master.m3u8', top);
  const playlist = fetch(playlistUrl).body;
  for (const line of playlist.split('\n')) {
    if (line && !line.startsWith('#')) fetch(playlistUrl.replace('index.m3u8', line));
  }
}
