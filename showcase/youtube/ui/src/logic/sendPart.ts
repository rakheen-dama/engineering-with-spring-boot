import type { Door } from "./uploadJob.ts";

/**
 * A part is given up when no byte has moved for so long (contracts/README.md, "Timeouts"). There is no limit on the whole: on a
 * slow line three parts at once take minutes, and one given up begins again from nothing.
 */
const STANDSTILL_MS = 30_000;
/** Once the browser has given all of it to the system, nothing moves any more that it could see; a slow line may need a while for the rest. */
const ANSWER_MS = 120_000;

/** XMLHttpRequest, because fetch can't tell how far a body has got. */
export const sendPart: Door["send"] = (url, bytes, progress, signal) =>
  new Promise((resolve) => {
    const xhr = new XMLHttpRequest();
    const stop = () => xhr.abort();
    let standstill = setTimeout(stop, STANDSTILL_MS);
    let furthest = 0;
    const none = () => resolve({ status: 0, etag: null });
    signal.addEventListener("abort", stop, { once: true });
    xhr.onloadend = () => {
      clearTimeout(standstill);
      signal.removeEventListener("abort", stop);
    };
    xhr.upload.onprogress = ({ loaded }) => {
      if (loaded > furthest) {
        furthest = loaded;
        clearTimeout(standstill);
        standstill = setTimeout(stop, loaded < bytes.size ? STANDSTILL_MS : ANSWER_MS);
      }
      progress(loaded);
    };
    xhr.onload = () => resolve({ status: xhr.status, etag: xhr.getResponseHeader("ETag") });
    xhr.onerror = xhr.onabort = none;
    xhr.open("PUT", url);
    xhr.send(bytes);
  });
