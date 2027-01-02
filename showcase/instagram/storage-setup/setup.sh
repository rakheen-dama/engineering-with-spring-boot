#!/bin/sh
# Prepares storage, once per `up`, and exits: the bucket, one key per service for its own prefixes, who may read what is
# published, and which events are sent. The only place that has the administrator's key. Every step may run again: it
# sets what should be there. Runs in the RustFS image, which has curl and a shell.
set -eu

: "${STORAGE_URL:?}" "${BUCKET:?}" "${STORAGE_ADMIN_SECRET:?}" "${POST_STORAGE_SECRET:?}" "${PROCESSING_STORAGE_SECRET:?}"
: "${EDGE_STORAGE_SECRET:?}" "${EVENTS_TARGET_ARN:?}"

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

key() {   # name secret policy
    send "key $1" PUT "/rustfs/admin/v3/add-user?accessKey=$1" "{\"secretKey\":\"$2\",\"status\":\"enabled\"}"
    send "what $1 may do" PUT "/rustfs/admin/v3/add-canned-policy?name=$1" "$3"
    send "$1 may do that" PUT "/rustfs/admin/v3/set-user-or-group-policy?policyName=$1&userOrGroup=$1&isGroup=false"
}

send "bucket $BUCKET" PUT "/$BUCKET"

key post-service "$POST_STORAGE_SECRET" '{"Version":"2012-10-17","Statement":[
  {"Effect":"Allow","Action":["s3:PutObject","s3:GetObject","s3:ListMultipartUploadParts","s3:AbortMultipartUpload"],
   "Resource":["arn:aws:s3:::'"$BUCKET"'/uploads/*"]}]}'

key processing-service "$PROCESSING_STORAGE_SECRET" '{"Version":"2012-10-17","Statement":[
  {"Effect":"Allow","Action":["s3:GetObject","s3:DeleteObject"],"Resource":["arn:aws:s3:::'"$BUCKET"'/uploads/*"]},
  {"Effect":"Allow","Action":["s3:GetObject","s3:PutObject","s3:DeleteObject"],
   "Resource":["arn:aws:s3:::'"$BUCKET"'/work/*","arn:aws:s3:::'"$BUCKET"'/media/*"]},
  {"Effect":"Allow","Action":["s3:ListBucket"],"Resource":["arn:aws:s3:::'"$BUCKET"'"],
   "Condition":{"StringLike":{"s3:prefix":["work/*","media/*"]}}}]}'

# Published files: for whoever shows the edge's secret, so an address of storage itself opens nothing.
send "the edge may read media/" PUT "/$BUCKET?policy" '{"Version":"2012-10-17","Statement":[
  {"Effect":"Allow","Principal":{"AWS":["*"]},"Action":["s3:GetObject"],"Resource":["arn:aws:s3:::'"$BUCKET"'/media/*"],
   "Condition":{"StringEquals":{"aws:Referer":"'"$EDGE_STORAGE_SECRET"'"}}}]}'

# uploads/ only: if our own writes sent events too, each would start work again.
send "events for uploads/" PUT "/$BUCKET?notification" '<NotificationConfiguration xmlns="http://s3.amazonaws.com/doc/2006-03-01/">
  <QueueConfiguration><Id>uploads</Id><Queue>'"$EVENTS_TARGET_ARN"'</Queue><Event>s3:ObjectCreated:*</Event>
  <Filter><S3Key><FilterRule><Name>prefix</Name><Value>uploads/</Value></FilterRule></S3Key></Filter></QueueConfiguration>
</NotificationConfiguration>'
