import { useState } from "react";
import { Bell as BellIcon, BellOff, CheckCheck } from "lucide-react";
import { Button } from "@/components/ui/button";
import { Popover, PopoverContent, PopoverTrigger } from "@/components/ui/popover";
import { cn } from "@/lib/utils";
import { post } from "./api";
import { Empty, ErrorBanner, Link } from "./components";
import { useAction, useData, useFacts } from "./context";
import { dateTime } from "./format";
import type { Notifications } from "./types";

// What the person was told. Money never waits for it: when notifications are away the bell says so, and nothing else on
// the page changes.

export function Bell() {
  const [open, setOpen] = useState(false);
  const told = useData<Notifications>("/api/notifications?limit=20", () => (open ? 3000 : null), { quiet: true });
  const read = useAction();
  const away = !!told.error;
  const unread = told.data?.unread ?? 0;
  useFacts(away ? [] : (told.data?.items[0]?.facts ?? []));

  const name = away ? "Notifications are unavailable" : unread ? `Notifications: ${unread} unread` : "Notifications";
  return (
    <Popover
      open={open}
      onOpenChange={(next) => {
        setOpen(next);
        if (next) told.reload(true);
      }}
    >
      <PopoverTrigger asChild>
        <Button size="sm" variant="ghost" data-testid="bell" data-service={away ? "unavailable" : "ok"} data-unread={away ? undefined : unread} aria-label={name} title={name} className="gap-1.5">
          {away ? <BellOff className="text-muted-foreground" /> : <BellIcon />}
          {away && <span className="text-xs font-normal text-muted-foreground">unavailable</span>}
          {!away && unread > 0 && <span data-testid="bell-unread" className="rounded-full bg-primary px-1.5 text-xs text-primary-foreground tabular-nums">{unread}</span>}
        </Button>
      </PopoverTrigger>
      <PopoverContent data-testid="bell-list" aria-label="Notifications">
        <div className="flex items-center justify-between border-b px-3 py-2">
          <h2 className="font-semibold">Notifications</h2>
          {!away && unread > 0 && (
            <Button
              size="xs"
              variant="ghost"
              data-testid="bell-mark-read"
              disabled={read.busy}
              onClick={() =>
                read.run(async () => {
                  await post("/api/notifications/read");
                  await told.reload(true);
                })
              }
            >
              <CheckCheck /> Mark all as read
            </Button>
          )}
        </div>
        <div className="max-h-96 overflow-auto p-1.5">
          {away && (
            <p role="status" data-testid="bell-away" className="px-2 py-3 text-muted-foreground">
              Notifications are unavailable right now. Your money isn't: payments go on, and you will be told about them once this is back.
            </p>
          )}
          <ErrorBanner error={read.error} testId="bell-error" />
          {!told.data && !away && <Empty>Loading…</Empty>}
          {told.data?.items.length === 0 && !away && <Empty>Nothing yet.</Empty>}
          <ul>
            {told.data?.items.map((n) => (
              <li key={n.movementId}>
                <Link
                  to={`/movements/${n.movementId}`}
                  data-testid="notification"
                  data-movement-id={n.movementId}
                  data-kind={n.kind}
                  data-read={n.read}
                  className="block rounded-md px-2 py-2 hover:bg-muted focus-visible:outline-2 focus-visible:outline-ring"
                  onClick={() => setOpen(false)}
                >
                  <span className={cn("block break-words", !n.read && "font-medium")}>{n.text}</span>
                  <span className="text-xs text-muted-foreground tabular-nums">
                    {dateTime(n.occurredAt)}{!n.read && " · new"}
                  </span>
                </Link>
              </li>
            ))}
          </ul>
        </div>
      </PopoverContent>
    </Popover>
  );
}
