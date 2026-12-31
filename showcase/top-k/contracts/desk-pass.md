# A desk's pass

`Authorization: Bearer <pass>` on `POST /v1/loans`. It says which desk hands in, and proves it without a database (gap 13).

    pass = <deskId> "." base64url(HMAC-SHA256(DESK_PASS_KEY, "desk-pass:v1:" + deskId)), without "="

- `deskId` is `[a-z0-9][a-z0-9-]{0,31}`. The key is the UTF-8 bytes of `DESK_PASS_KEY` as it stands (not decoded), at least 32 characters, or the service doesn't start.
- **Checking:** cut at the first `.`, make the right pass for that desk, and compare the two **as text**, in constant time. Don't decode what was sent: the last letter has two bits that decoding drops, and a changed pass would pass.
- The scheme's name may be in any case. Anything else that isn't exactly a pass is 401 `pass-invalid`, always with the same text, and with `WWW-Authenticate: Bearer`.
- `BLOCKED_DESKS` (ids with commas, default none): a **right** pass of such a desk is 403 `desk-blocked`. With a wrong one it is 401 like everybody's.
- Checked before the body is read, after the caller token.

**It never appears** in a log, trace, error, metric or answer, whole or in part. The desk's id may. The gateway passes the header on unchanged on this one route and drops it on every other; it doesn't look at it.

**Who makes passes:** the stand-in (it is given the key), QA (from `.env`), in production an office tool. **Stated limit:** no expiry; a new key ends all passes at once.

Test vectors, with a key of their own: `vectors/passes.json`.
