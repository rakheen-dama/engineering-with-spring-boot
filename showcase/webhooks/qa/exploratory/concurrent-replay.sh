#!/usr/bin/env bash
# Exploratory (QA 2026-12-17, local): three replays of the same dead delivery at once. Expected: exactly one 202, the
# others 409, and the merchant books the order once. Takes 2-4 minutes (the delivery must die first).
set -euo pipefail
B=${BASE_URL:-http://localhost:31100}; A=acct_qa_replay; H=qareplay
M=${MERCHANT_BASE:-http://merchant-app:31104}   # the demo merchant as delivery-service reaches it (k3d: http://merchant-app:8080)
j() { python3 -c "import json,sys; d=json.load(sys.stdin); print($1)"; }
curl -sf -X PUT "$B/api/demo-merchant/hooks/$H/behaviour" -H 'content-type: application/json' -d '{"rules":[],"refuseChallenge":false}' >/dev/null
curl -sf -X DELETE "$B/api/demo-merchant/hooks/$H/requests" >/dev/null || true
reg=$(curl -sf -X POST "$B/api/accounts/$A/endpoints" -H 'content-type: application/json' -d "{\"url\":\"$M/hooks/$H\",\"eventTypes\":[\"order.paid\"]}")
secret=$(echo "$reg" | j "d['secret']"); ep=$(echo "$reg" | j "d['endpoint']['id']")
curl -sf -X PUT "$B/api/demo-merchant/hooks/$H/secrets" -H 'content-type: application/json' -d "{\"secrets\":[\"$secret\"]}" >/dev/null
curl -sf -X PUT "$B/api/demo-merchant/hooks/$H/behaviour" -H 'content-type: application/json' -d '{"rules":[{"action":"fail","status":500}],"refuseChallenge":false}' >/dev/null
sleep 2
order=$(curl -sf -X POST "$B/api/accounts/$A/orders" -H 'content-type: application/json' -d '{"amountCents":777}' | j "d['id']")
curl -sf -X POST "$B/api/accounts/$A/orders/$order/pay" >/dev/null
echo "endpoint $ep order $order: waiting for the order.paid delivery to die"
for i in $(seq 1 60); do
  d=$(curl -sf "$B/api/accounts/$A/deliveries?status=DEAD&limit=5" | j "d['items'][0]['id'] if d['items'] else ''")
  [[ -n "$d" ]] && break; sleep 5
done
[[ -n "$d" ]] || { echo "no dead delivery after 5 min"; exit 2; }
curl -sf -X PUT "$B/api/demo-merchant/hooks/$H/behaviour" -H 'content-type: application/json' -d '{"rules":[],"refuseChallenge":false}' >/dev/null
echo "delivery $d is DEAD; three replays at once:"
for k in 1 2 3; do curl -s -o /dev/null -w "%{http_code}\n" -X POST "$B/api/accounts/$A/deliveries/$d/replay" & done | sort | tee /tmp/replays.$$
wait
sleep 40
status=$(curl -sf "$B/api/accounts/$A/deliveries/$d" | j "d['delivery']['status']")
rev=$(curl -sf "$B/api/demo-merchant/accounts/$A/revenue" | j "d['count']")
echo "after 40 s: delivery $status, revenue $rev"
c202=$(grep -c 202 /tmp/replays.$$ || true); rm -f /tmp/replays.$$
curl -sf -X POST "$B/api/accounts/$A/endpoints/$ep/disable" >/dev/null
[[ "$c202" == 1 && "$status" == DELIVERED && "$rev" == 1 ]]
