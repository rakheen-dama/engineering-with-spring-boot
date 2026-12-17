#!/usr/bin/env bash
# Exploratory (QA 2026-12-17, k3d): delivery-service with several replicas (the HPA's 2-3 on k3d).
#  1. No duplicate claims: 40 orders to a healthy endpoint; every order.created arrives exactly once (no "duplicate").
#  2. The per-endpoint cap across replicas: with every request held, how many are in flight at once? The design caps
#     4 per claim (per replica), so up to 4 x replicas is the documented caveat (PLAN.md, DEPLOYMENT.md).
# Prints the numbers; exits 1 if any order.created arrived twice or not at all.
set -euo pipefail
B=${BASE_URL:-http://webhooks.localhost:38080}; M=${MERCHANT_BASE:-http://merchant-app:8080}; A=acct_qa_k3d; H=qak3d
j() { python3 -c "import json,sys; d=json.load(sys.stdin); print($1)"; }
reset_hook() {
  curl -sf -X PUT "$B/api/demo-merchant/hooks/$H/behaviour" -H 'content-type: application/json' -d '{"rules":[],"refuseChallenge":false}' >/dev/null
  curl -sf -X DELETE "$B/api/demo-merchant/hooks/$H/requests" >/dev/null || true
}
T=$(mktemp -d); trap 'rm -rf "$T"' EXIT
reset_hook
reg=$(curl -sf -X POST "$B/api/accounts/$A/endpoints" -H 'content-type: application/json' -d "{\"url\":\"$M/hooks/$H\",\"eventTypes\":[\"order.created\"]}")
secret=$(echo "$reg" | j "d['secret']"); ep=$(echo "$reg" | j "d['endpoint']['id']")
curl -sf -X PUT "$B/api/demo-merchant/hooks/$H/secrets" -H 'content-type: application/json' -d "{\"secrets\":[\"$secret\"]}" >/dev/null
sleep 3
echo "replicas: $(kubectl --context k3d-showcase -n showcase-webhooks get deploy delivery-service -o jsonpath='{.status.readyReplicas}')"

for i in $(seq 1 40); do curl -sf -X POST "$B/api/accounts/$A/orders" -H 'content-type: application/json' -d '{"amountCents":100}' >/dev/null & done; wait
sleep 15
curl -sf "$B/api/demo-merchant/hooks/$H/requests?limit=500" > "$T/req.json"
T="$T" python3 - <<'PY'
import json, collections, os
d = json.load(open(os.environ["T"] + "/req.json")); rs = d if isinstance(d, list) else d.get("requests", d.get("items", []))
created = [r for r in rs if r.get("type") == "order.created"]
ids = collections.Counter(r["webhookId"] for r in created)
verdicts = collections.Counter(r.get("verdict") for r in created)
print(f"1. order.created received: {len(created)}, distinct webhook-ids: {len(ids)}, verdicts: {dict(verdicts)}")
open(os.environ["T"] + "/ok", "w").write("1" if len(ids) == 40 and len(created) == 40 else "0")
PY

reset_hook
curl -sf -X PUT "$B/api/demo-merchant/hooks/$H/behaviour" -H 'content-type: application/json' -d '{"rules":[{"action":"hold"}],"refuseChallenge":false}' >/dev/null
for i in $(seq 1 20); do curl -sf -X POST "$B/api/accounts/$A/orders" -H 'content-type: application/json' -d '{"amountCents":100}' >/dev/null & done; wait
sleep 6
held=$(curl -sf "$B/api/demo-merchant/hooks/$H" | j "len(d.get('held', []))")
echo "2. requests held at once with 20 pending: $held (cap 4 per replica)"
curl -sf -X POST "$B/api/demo-merchant/hooks/$H/release" >/dev/null 2>&1 || true
reset_hook
curl -sf -X POST "$B/api/accounts/$A/endpoints/$ep/disable" >/dev/null || true
[ "$(cat "$T/ok")" = 1 ]
