# The edge: watching

nginx at `http://localhost:31140` (`WATCH_BASE_URL`), configured in `edge/`. It checks a token, then answers from its cache or asks
storage. Published files never change, so they are kept until the edge starts again (512 MB, the least recently used go first; a burst can go over it for some seconds), also while
storage is away. In production this is a CDN with its own signed addresses.

## The address

```
/v/<token>/<expires>/<clip id>/<file>
token = base64url( md5( "<expires>/<clip id> <EDGE_SECRET>" ) ), without "="      (22 characters)
```

- `expires`: Unix time in seconds. video-service signs for 6 hours from now.
- `<file>`: a path below the clip's own folder, e.g. `master.m3u8`, `720p/00000.m4s`, `still.jpg`: letters, digits, `_`, `-`, with
  single dots and slashes between them.
- One token opens every file of one clip: a playlist's relative addresses carry it along. So `playlistUrl` is
  `WATCH_BASE_URL + /v/<token>/<expires>/<clip id>/ + playlist`.
- `vectors/watching.json` has cases that must and must not pass.
- **In a test, alter the token's first character, not its last:** 22 characters hold 4 bits more than the 16 bytes need, and nginx
  ignores them, so sixteen different last characters make the same token.

| Answer | When |
|---|---|
| 200 | `X-Cache-Status`: `HIT`, `MISS`, `STALE`, `UPDATING` |
| 403 | the token isn't right, or the method isn't `GET` or `HEAD` |
| 410 | it was right, and has expired: ask `watch` again |
| 404 | no token, not such an address, or storage has no such file |
| 502, 504 | storage isn't answering (504 after 2 s to connect or 10 s without a byte) and the edge hasn't got the file |

Every answer, errors too, has `Access-Control-Allow-Origin: *` and `Access-Control-Expose-Headers: X-Cache-Status`. Whoever has the
address may use it from anywhere: it is the permission. Tokens aren't tied to a person. MD5 is what nginx's module knows; fine for an
address that lives 6 hours, and a stated limit.

## The log

One JSON line per request in the container's log, without the token:

```json
{"time":"2026-12-18T19:05:32+00:00","at":"watching","method":"GET","status":200,"clip":"6f1c…","file":"720p/00000.m4s","cache":"HIT","storage":"","bytes":1310720,"seconds":0.004}
```

`storage` is what storage answered, empty when it wasn't asked. nginx's own error log is off for requests, because it would write the
whole address.
