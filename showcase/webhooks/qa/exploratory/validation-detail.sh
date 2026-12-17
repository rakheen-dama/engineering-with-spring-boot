#!/usr/bin/env bash
# Finding (QA 2026-12-17, local, minor): a request that fails bean validation answers a ProblemDetail whose detail is
# only "Validation failure", without the field or the rule. The UI can't say what to fix (e.g. an empty URL or an
# unknown event type when adding an endpoint; a hook name with an underscore on the demo merchant).
# Expected: the detail (or an errors list) names each invalid field. Exits 1 while the problem is present.
set -euo pipefail
B=${BASE_URL:-http://localhost:31100}
a=$(curl -s -X POST "$B/api/accounts/acct_qa_x/endpoints" -H 'content-type: application/json' -d '{"url":"","eventTypes":["order.refunded"]}')
b=$(curl -s -X PUT "$B/api/demo-merchant/hooks/qa_x/behaviour" -H 'content-type: application/json' -d '{"rules":[],"refuseChallenge":false}')
echo "register with empty url + unknown type -> $a"
echo "hook name with underscore -> $b"
[[ "$a" == *url* && "$b" == *name* ]]
