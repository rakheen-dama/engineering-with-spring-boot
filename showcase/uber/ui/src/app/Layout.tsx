import type { ReactNode } from "react";

/**
 * The road and the pavement, with the kerb between them. On a phone the map is above; on a desk it is beside. The panel
 * comes first for the keyboard and for screen readers: everything can be done there.
 */
export function MapAndPanel({ map, kerb, children }: { map: ReactNode; kerb: ReactNode; children: ReactNode }) {
  return (
    <div className="flex min-h-(--room) flex-col bg-card md:h-(--room) md:flex-row">
      <div className="order-3 min-w-0 flex-1 space-y-4 bg-card px-4 py-5 sm:px-6 md:order-1 md:w-[25rem] md:flex-none md:overflow-y-auto">{children}</div>
      <div className="order-2 flex flex-col md:flex-row">{kerb}</div>
      <div className="order-1 h-[33dvh] min-h-52 md:order-3 md:h-auto md:min-h-0 md:flex-1">{map}</div>
    </div>
  );
}
