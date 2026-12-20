#!/bin/sh
# Prepares storage, once per `up`, and exits: the bucket, and activity-service's key, which opens this bucket only. The one
# place that has the administrator's key. Every step may run again: it sets what should be there. Runs in the RustFS image,
# which has curl and a shell.
set -eu

: "${STORAGE_URL:?}" "${BUCKET:?}" "${STORAGE_ADMIN_SECRET:?}" "${ACTIVITY_STORAGE_SECRET:?}"

# send <what> <method> <path?query> [body]: signed by the administrator. Anything but a 2xx stops the script.
send() {
    answer="$(printf 'user = "storage-admin:%s"\n' "$STORAGE_ADMIN_SECRET" \
        | curl -sS --max-time 10 -K - --aws-sigv4 "aws:amz:us-east-1:s3" -X "$2" -w '\n%{http_code}' \
            --data-binary "${4:-}" "$STORAGE_URL$3")"
    status="$(printf '%s' "$answer" | tail -n 1)"
    case "$status" in
        2??) echo "storage-setup: $1" ;;
        *) echo "storage-setup: $1 failed: $answer" >&2; exit 1 ;;
    esac
}

send "bucket $BUCKET" PUT "/$BUCKET"

key=activity-service
send "key $key" PUT "/rustfs/admin/v3/add-user?accessKey=$key" "{\"secretKey\":\"$ACTIVITY_STORAGE_SECRET\",\"status\":\"enabled\"}"
send "what $key may do" PUT "/rustfs/admin/v3/add-canned-policy?name=$key" '{"Version":"2012-10-17","Statement":[
  {"Effect":"Allow","Action":["s3:GetObject","s3:PutObject","s3:DeleteObject"],"Resource":["arn:aws:s3:::'"$BUCKET"'/*"]},
  {"Effect":"Allow","Action":["s3:ListBucket"],"Resource":["arn:aws:s3:::'"$BUCKET"'"]}]}'
send "$key may do that" PUT "/rustfs/admin/v3/set-user-or-group-policy?policyName=$key&userOrGroup=$key&isGroup=false"
