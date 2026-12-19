import { cn } from "@/lib/utils";
import type { QualityName } from "../app/types";
import { clock } from "../logic/format";
import { told, type Stretch } from "../logic/trail";

// How a quality looks, wherever it is drawn: the finer the picture, the stronger and the higher.
export const looks: Record<QualityName, { color: string; height: string }> = {
  "720p": { color: "var(--q-720)", height: "100%" },
  "480p": { color: "var(--q-480)", height: "66%" },
  "240p": { color: "var(--q-240)", height: "33%" },
};

export function Swatch({ quality }: { quality: QualityName }) {
  return (
    <span aria-hidden className="inline-flex h-3 w-2 items-end">
      <span className="w-full rounded-[1px]" style={{ height: looks[quality].height, background: looks[quality].color }} />
    </span>
  );
}

const percent = (n: number, of: number) => `${(100 * n) / of}%`;

/** Along the clip's length: the quality each stretch was really shown in. A stretch wide enough says so in words. */
export function QualityTrail({ trail, length }: { trail: Stretch[]; length: number }) {
  return (
    <div data-testid="quality-trail" role="img" aria-label={`Quality shown: ${told(trail, clock)}`} className="pointer-events-none absolute inset-0">
      {trail.map((s) => {
        const look = looks[s.quality as QualityName];
        return (
          <div key={s.from} data-quality={s.quality} data-from={s.from.toFixed(3)} data-to={s.to.toFixed(3)} title={`${s.quality}, ${clock(s.from)} to ${clock(s.to)}`}
            className="@container absolute inset-y-0" style={{ left: percent(s.from, length), width: percent(s.to - s.from, length) }}>
            <span className="absolute inset-x-0 top-0 flex h-7 items-end"><span className={cn("w-full")} style={{ height: look.height, background: look.color }} /></span>
            <span className="absolute top-8 left-0.5 hidden text-xs text-muted-foreground @min-[2.5rem]:block">{s.quality}</span>
          </div>
        );
      })}
    </div>
  );
}
