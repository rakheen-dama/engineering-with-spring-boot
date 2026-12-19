// S3's signatures (AWS Signature Version 4) in a few lines, so these checks depend on no SDK: the services' own SDK must
// not be what proves the services' addresses.
import { createHash, createHmac } from "node:crypto";

const REGION = "us-east-1";
const sha256 = (data) => createHash("sha256").update(data).digest("hex");
const hmac = (key, data) => createHmac("sha256", key).update(data).digest();
const encode = (text) => encodeURIComponent(text).replace(/[!'()*]/g, (c) => `%${c.charCodeAt(0).toString(16).toUpperCase()}`);
const query = (params) => Object.keys(params).sort().map((k) => `${encode(k)}=${encode(params[k])}`).join("&");

function sign(secret, date, request) {
  const scope = `${date.slice(0, 8)}/${REGION}/s3/aws4_request`;
  const key = [REGION, "s3", "aws4_request"].reduce(hmac, hmac(`AWS4${secret}`, date.slice(0, 8)));
  return createHmac("sha256", key).update(`AWS4-HMAC-SHA256\n${date}\n${scope}\n${sha256(request)}`).digest("hex");
}

const now = () => new Date().toISOString().replace(/[-:]|\.\d{3}/g, "");

/** An address anyone may use until it expires: what video-service hands to a browser. */
export function presign({ base, path, key, secret, method = "PUT", params = {}, seconds = 3600 }) {
  const date = now();
  const all = {
    ...params, "X-Amz-Algorithm": "AWS4-HMAC-SHA256", "X-Amz-Credential": `${key}/${date.slice(0, 8)}/${REGION}/s3/aws4_request`,
    "X-Amz-Date": date, "X-Amz-Expires": String(seconds), "X-Amz-SignedHeaders": "host",
  };
  const request = [method, path, query(all), `host:${new URL(base).host}\n`, "host", "UNSIGNED-PAYLOAD"].join("\n");
  return `${base}${path}?${query(all)}&X-Amz-Signature=${sign(secret, date, request)}`;
}

/** One signed call to storage itself: {status, text, headers}. */
export async function s3({ base, key, secret }, method, path, { params = {}, body = "", extra = {} } = {}) {
  const date = now();
  const hash = sha256(body);
  const signed = "host;x-amz-content-sha256;x-amz-date";
  const headers = `host:${new URL(base).host}\nx-amz-content-sha256:${hash}\nx-amz-date:${date}\n`;
  const signature = sign(secret, date, [method, path, query(params), headers, signed, hash].join("\n"));
  const r = await fetch(`${base}${path}?${query(params)}`, {
    method, body: method === "GET" || method === "HEAD" ? undefined : body,
    headers: {
      ...extra, "x-amz-date": date, "x-amz-content-sha256": hash,
      Authorization: `AWS4-HMAC-SHA256 Credential=${key}/${date.slice(0, 8)}/${REGION}/s3/aws4_request,SignedHeaders=${signed},Signature=${signature}`,
    },
    signal: AbortSignal.timeout(10_000),
  });
  return { status: r.status, text: await r.text(), headers: r.headers };
}
