#!/usr/bin/env bash
# Exploratory (QA 2026-12-17, k3d): one delivery-service replica SIGKILLed (containerd, as infra.ts does) during a
# burst of 30 orders, the others keep running. Expected: every order.created reaches the merchant at least once and is
# applied exactly once (at-least-once delivery, dedupe by webhook-id); nothing is left PENDING or IN_FLIGHT after the
# 30 s lease. Exits 1 if an order is missing, applied twice, or a delivery is stuck.
set -euo pipefail
B=${BASE_URL:-http://webhooks.localhost:38080}; M=${MERCHANT_BASE:-http://merchant-app:8080}; A=${QA_ACCOUNT:-acct_qa_k3d2}; H=qak3d2
C=k3d-showcase; NS=showcase-webhooks
j() { python3 -c "import json,sys; d=json.load(sys.stdin); print($1)"; }
T=$(mktemp -d); trap 'rm -rf "$T"' EXIT
# A clean slate: an earlier run's endpoint on this account would also deliver here, signed with another secret.
for e in $(curl -sf "$B/api/accounts/$A/endpoints" | j "' '.join(x['id'] for x in (d.get('items', d) if isinstance(d, dict) else d) if x.get('status') != 'DISABLED')"); do
  curl -sf -X POST "$B/api/accounts/$A/endpoints/$e/disable" >/dev/null
done
curl -sf -X PUT "$B/api/demo-merchant/hooks/$H/behaviour" -H 'content-type: application/json' -d '{"rules":[],"refuseChallenge":false}' >/dev/null
curl -sf -X DELETE "$B/api/demo-merchant/hooks/$H/requests" >/dev/null || true
reg=$(curl -sf -X POST "$B/api/accounts/$A/endpoints" -H 'content-type: application/json' -d "{\"url\":\"$M/hooks/$H\",\"eventTypes\":[\"order.created\"]}")
secret=$(echo "$reg" | j "d['secret']"); ep=$(echo "$reg" | j "d['endpoint']['id']")
curl -sf -X PUT "$B/api/demo-merchant/hooks/$H/secrets" -H 'content-type: application/json' -d "{\"secrets\":[\"$secret\"]}" >/dev/null
sleep 3
read -r node id < <(kubectl --context $C -n $NS get pods -l app.kubernetes.io/name=delivery-service \
  -o jsonpath='{.items[0].spec.nodeName} {.items[0].status.containerStatuses[0].containerID}') || true   # no trailing newline: read returns 1
for i in $(seq 1 30); do curl -sf -X POST "$B/api/accounts/$A/orders" -H 'content-type: application/json' -d '{"amountCents":100}' >/dev/null & sleep 0.05; done
docker exec "$node" ctr -n k8s.io task kill -s SIGKILL "${id#containerd://}" && echo "SIGKILLed one replica (${id:13:12}) mid-burst"
wait
sleep 45
curl -sf "$B/api/demo-merchant/hooks/$H/requests?limit=500" > "$T/req.json"
curl -sf "$B/api/accounts/$A/deliveries?limit=100" > "$T/del.json"
T="$T" python3 - <<'PY'
import json, collections, os
t = os.environ["T"]
d = json.load(open(t + "/req.json")); rs = d if isinstance(d, list) else d.get("requests", d.get("items", []))
created = [r for r in rs if r.get("type") == "order.created"]
applied = collections.Counter(r["webhookId"] for r in created if r.get("verdict") == "applied")
v = collections.Counter(r.get("verdict") for r in created)
dd = json.load(open(t + "/del.json")); items = dd.get("items", dd) if isinstance(dd, dict) else dd
st = collections.Counter(x["status"] for x in items)
print(f"requests: {len(created)}, applied ids: {len(applied)}, applied twice: {sum(1 for c in applied.values() if c > 1)}, verdicts: {dict(v)}")
print(f"deliveries: {dict(st)}")
ok = len(applied) == 30 and all(c == 1 for c in applied.values()) and set(st) == {"DELIVERED"} and sum(st.values()) == 30
open(t + "/ok", "w").write("1" if ok else "0")
PY
curl -sf -X POST "$B/api/accounts/$A/endpoints/$ep/disable" >/dev/null || true
[ "$(cat "$T/ok")" = 1 ]
