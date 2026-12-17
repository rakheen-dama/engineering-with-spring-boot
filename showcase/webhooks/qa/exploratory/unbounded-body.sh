#!/usr/bin/env bash
# Finding (QA 2026-12-17, local, minor): the API takes a 5 MB JSON body (an order with a large unknown field) and
# answers 201. Nothing bounds request bodies at the gateway, so any client can make every service parse megabytes.
# Expected: 413 (or 400) as ProblemDetail above a small limit (e.g. 64 KB). Exits 1 while the problem is present.
set -euo pipefail
BASE_URL=${BASE_URL:-http://localhost:31100}
body=$(python3 -c 'import json; print(json.dumps({"amountCents": 1, "pad": "x" * 5_000_000}))')
code=$(printf '%s' "$body" | curl -s -o /dev/null -w '%{http_code}' -H 'content-type: application/json' --data-binary @- "$BASE_URL/api/accounts/acct_qa_x/orders")
echo "POST 5 MB order -> $code"
[[ "$code" == 413 || "$code" == 400 ]]
