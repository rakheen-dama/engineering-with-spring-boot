import { StatusBadge } from "./components";
import { time } from "./format";
import type { DeliveryStatus, Endpoint, EndpointHealth } from "./types";

export function EndpointStatusBadge({ status }: { status: Endpoint["status"] }) {
  switch (status) {
    case "ACTIVE":
      return <StatusBadge tone="ok" testId="endpoint-status">Active</StatusBadge>;
    case "PENDING_VERIFICATION":
      return <StatusBadge tone="pending" testId="endpoint-status">Pending verification</StatusBadge>;
    default:
      return <StatusBadge tone="warn" testId="endpoint-status">Disabled</StatusBadge>;
  }
}

/** Delivery-side health, from delivery-service (undefined: it has no copy of the endpoint yet). */
export function HealthBadge({ health }: { health: EndpointHealth | undefined }) {
  if (!health) return <StatusBadge tone="pending" testId="endpoint-health">No deliveries yet</StatusBadge>;
  switch (health.state) {
    case "HEALTHY":
      return <StatusBadge tone="ok" testId="endpoint-health">Healthy</StatusBadge>;
    case "FAILING":
      return <StatusBadge tone="warn" testId="endpoint-health">Failing ({health.consecutiveFailures})</StatusBadge>;
    case "OPEN":
      return <StatusBadge tone="error" testId="endpoint-health">Circuit open until {time(health.openUntil)}</StatusBadge>;
    case "PROBING":
      return <StatusBadge tone="warn" testId="endpoint-health">Circuit half-open: next attempt is a probe</StatusBadge>;
    case "GONE":
      return <StatusBadge tone="error" testId="endpoint-health">Gone (answered 410)</StatusBadge>;
  }
}

const deliveryTone = { PENDING: "pending", IN_FLIGHT: "info", DELIVERED: "ok", DEAD: "error", CANCELLED: "warn" } as const;
const deliveryWord = { PENDING: "Pending", IN_FLIGHT: "In flight", DELIVERED: "Delivered", DEAD: "Dead", CANCELLED: "Cancelled" };

export function DeliveryStatusBadge({ status }: { status: DeliveryStatus }) {
  return <StatusBadge tone={deliveryTone[status]} testId="delivery-status">{deliveryWord[status]}</StatusBadge>;
}

export function verdictTone(verdict: string) {
  if (verdict.startsWith("applied") || verdict === "challenge echoed") return "ok" as const;
  if (verdict === "duplicate") return "info" as const;
  if (verdict === "failed on purpose" || verdict === "challenge refused") return "warn" as const;
  return "error" as const;
}
