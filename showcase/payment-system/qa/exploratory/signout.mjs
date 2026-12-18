// Signing out (or a session that ends) while the page's own requests are under way: every answer must be the thing asked
// for or 401, never a 5xx.
import { Staff, check, finish, tally } from "./lib.mjs";
const codes = [], later = [];
for (let round = 0; round < 8; round++) {                        // the sign-in allows 10 tries a minute
  const s = await Staff.in("demo"), cookie = s.cookies.COPPERBELL_SESSION, paths = ["/api/payments", "/api/balance", "/api/session", "/api/developers", "/api/webhook-deliveries"];
  const asked = Array.from({ length: 40 }, (_, i) => { const t = new Staff("demo"); t.cookies = { ...s.cookies }; return new Promise((r) => setTimeout(r, i)).then(() => t.call("GET", paths[i % 5])); });
  await new Promise((r) => setTimeout(r, 15));
  const out = await s.call("DELETE", "/api/session");
  codes.push(`sign-out ${out.status}`, ...(await Promise.all(asked)).map((r) => `${r.status} ${r.code ?? r.text.slice(0, 120)}`));
  const old = new Staff("demo"); old.cookies = { ...s.cookies };
  old.cookies.COPPERBELL_SESSION = cookie;
  await new Promise((r) => setTimeout(r, 1000));
  later.push((await old.call("GET", "/api/payments")).status);
}
check(!codes.some((c) => /^(sign-out )?(5|0)/.test(c)), "320 requests around 8 sign-outs", tally(codes));
check(later.every((c) => c === 401), "the old cookie a second later", tally(later));
finish();
