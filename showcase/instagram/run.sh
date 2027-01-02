#!/usr/bin/env bash
# Halfstop, the instagram showcase. One command:
#   ./run.sh up [--replace] [--no-build]   build images, start everything, wait until ready, print URLs
#   ./run.sh down | status | logs [service] | reset (also deletes the data)
#   ./run.sh infra                         everything but the five services, for bootRun (storage's API on 31141)
# The shared logic is in ../templates/run.sh, which reads the variables below.
# shellcheck disable=SC2034
# shellcheck source-path=SCRIPTDIR

APP_ID=instagram
APP_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
IMAGES="gateway post-service follow-service feed-service"      # processing-service has a Dockerfile: build_images below
HEALTH_URL=http://localhost:31100/api/system/health
INFRA="dynamodb sqs redis-1 redis-2 redis-3 temporal edge jaeger"     # edge brings storage, its relay and its setup
SECRET_VARS="POST_REDIS_PASSWORD
 STORAGE_ADMIN_SECRET POST_STORAGE_SECRET PROCESSING_STORAGE_SECRET EDGE_STORAGE_SECRET STORAGE_EVENTS_TOKEN
 GATEWAY_TO_POST_TOKEN GATEWAY_TO_FOLLOW_TOKEN GATEWAY_TO_FEED_TOKEN GATEWAY_TO_PROCESSING_TOKEN
 FEED_TO_POST_TOKEN FEED_TO_FOLLOW_TOKEN PROCESSING_TO_POST_TOKEN"
URLS="Halfstop|http://localhost:31100
API docs|http://localhost:31100/swagger-ui.html
Temporal|http://localhost:31127
Jaeger|http://localhost:31130
DynamoDB|http://localhost:31144 (access keys postservice, followservice, feedservice; region eu-west-1)
SQS|http://localhost:31145"

# shellcheck source=../templates/run.sh
source "$APP_DIR/../templates/run.sh"

# Paketo's images have no ffmpeg, so processing-service's is built by Docker, from its boot jar.
build_images() {
    local tasks=(":$APP_ID:processing-service:bootJar")
    for image in $IMAGES; do tasks+=(":$APP_ID:$image:bootBuildImage"); done
    say "Building images: $IMAGES processing-service"
    (cd "$REPO_ROOT" && ./gradlew -p showcase "${tasks[@]}" -q)
    compose build -q processing-service
}

# `infra` also publishes storage's API and sends its events to this machine, for services started with bootRun.
cmd_infra() {
    local services
    read -r -a services <<<"$INFRA"
    compose -f "$APP_DIR/compose.infra.yaml" up -d --wait "${services[@]}"
}

showcase_main "$@"

# Something to look at, if nobody has posted yet. In the background: `up` is done when the app is.
if [ "${1:-}" = up ]; then
    mkdir -p "$APP_DIR/build"
    nohup python3 -I "$APP_DIR/samples.py" </dev/null >"$APP_DIR/build/samples.log" 2>&1 &
    echo "  An empty app gets six photos and three short videos within a few minutes (build/samples.log)"
fi
