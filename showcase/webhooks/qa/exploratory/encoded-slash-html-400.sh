#!/usr/bin/env bash
# Finding (QA 2026-12-17, local, minor): a path with an encoded slash (%2F) is refused by Tomcat itself, before Spring,
# with Tomcat's HTML error page: not a ProblemDetail and no X-Trace-Id, unlike every other error from the API.
# Expected: application/problem+json (the gateway's error contract). Exits 1 while the problem is present.
set -euo pipefail
BASE_URL=${BASE_URL:-http://localhost:31100}
fail=0
for path in "/api/accounts/acct_x%2F..%2Facct_y/endpoints" "/api/demo-merchant/hooks/a%2Fb/behaviour"; do
  out=$(curl -s -o /dev/null -w '%{http_code} %{content_type}' -X GET "$BASE_URL$path")
  echo "GET $path -> $out"
  [[ "$out" == *problem+json* ]] || fail=1
done
exit $fail
