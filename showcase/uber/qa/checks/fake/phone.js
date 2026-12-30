// The fake driver's phone (contracts/phone.md): position, pings and the push stream, in a dedicated worker.
let duty = null;
const metres = (a, b) => {
  const rad = Math.PI / 180;
  const h = Math.sin(((b.lat - a.lat) * rad) / 2) ** 2 + Math.cos(a.lat * rad) * Math.cos(b.lat * rad) * Math.sin(((b.lng - a.lng) * rad) / 2) ** 2;
  return 2 * 6372797.560856 * Math.asin(Math.sqrt(h));
};
const call = (method, path, body) =>
  fetch(path, { method, headers: { "X-Acting-As": duty.who, "Content-Type": "application/json" }, body: body && JSON.stringify(body), signal: AbortSignal.timeout(2000) });

async function ping(d) {
  const sent = { at: Date.now(), place: { ...d.place } };
  d.busy = true;
  d.next = sent.at + 2000;
  const taken = await call("POST", "/api/driver/position", { session: d.session, seq: ++d.seq, ...sent.place }).then((r) => r.status === 204, () => false);
  if (taken) [d.last, d.next] = [sent, 0];
  else d.last = d.last && { ...d.last, lost: true };
  d.busy = false;
  postMessage({ state: taken ? "on" : Date.now() - (d.last?.at ?? 0) > 10_000 ? "not-found" : "on", taken, pings: d.seq });
}
async function listen(d) {
  while (duty === d) {
    try {
      const reader = (await fetch("/api/driver/push", { headers: { "X-Acting-As": d.who } })).body.pipeThrough(new TextDecoderStream()).getReader();
      for (let part = await reader.read(); !part.done && duty === d; part = await reader.read()) if (part.value.includes("event:")) postMessage({ look: true });
    } catch {}
    await new Promise((r) => setTimeout(r, 1000));
  }
}
setInterval(() => {
  if (!duty) return;
  const { place, to, last } = duty;
  if (to) {
    const left = metres(place, to);
    const part = Math.min(1, 12 / Math.max(left, 0.01));
    duty.place = { lat: place.lat + (to.lat - place.lat) * part, lng: place.lng + (to.lng - place.lng) * part };
    postMessage({ place: duty.place });
  }
  if (duty.busy || Date.now() < duty.next) return;
  if (!last || last.lost || Date.now() - last.at >= 20_000 || metres(last.place, duty.place) + metres(place, duty.place) > 100) ping(duty);
}, 1000);
onmessage = async ({ data }) => {
  if (data.on) {
    duty = { who: data.who, place: data.place, session: crypto.randomUUID(), seq: 0, next: 0, to: null };
    listen(duty);
    ping(duty);
  } else if (data.off && duty) {
    await call("POST", "/api/driver/off-duty", { session: duty.session }).catch(() => {});
    duty = null;
  } else if (duty) duty.to = data.to;
};
