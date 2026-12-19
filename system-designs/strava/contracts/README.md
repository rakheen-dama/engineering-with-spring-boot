# Contracts

What the services promise each other, the phones and the athletes' friends, as spec files. No shared Java: every
service has its own records for what it sends and receives, so each can change on its own as long as it keeps these.

| File | Owner | Read by |
|---|---|---|
| `openapi/activity-service.yaml` | activity-service | phones and friends (through the gateway) |
| `openapi/live-service.yaml` | live-service | phones and friends (through the gateway); activity-service (`/internal/live/**`, episode 9's ❌ only) |
| `openapi/leaderboard-service.yaml` | leaderboard-service | everyone (through the gateway); activity-service (`/internal/activities`, episode 10's ❌ only) |
| `events/activity.schema.json` | activity-service, topic `strava.activities` | leaderboard-service |
| `events/friendship.schema.json` | activity-service, topic `strava.friendships` | live-service |
