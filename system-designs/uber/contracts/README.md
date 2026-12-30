# Contracts

What the services promise each other, the riders and the drivers, as spec files. No shared Java: every service has its
own records for what it sends and receives, so each can change on its own as long as it keeps these.

| File | Owner | Read by |
|---|---|---|
| `openapi/ride-service.yaml` | ride-service | riders and drivers (through the gateway); matching-service (`/internal/**`) |
| `openapi/location-service.yaml` | location-service | drivers' phones (through the gateway); matching-service (`/internal/**`) |
| `events/ride-request.schema.json` | ride-service, topic `uber.ride-requests` | matching-service |
| `events/ride-update.schema.json` | ride-service, topic `uber.ride-updates` | matching-service |
| `events/driver.schema.json` | ride-service, topic `uber.drivers` | location-service |

The caller is the `X-User-Id` header everywhere, trusted as it is (authentication is out of scope).
