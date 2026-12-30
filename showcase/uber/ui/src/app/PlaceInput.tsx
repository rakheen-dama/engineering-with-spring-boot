import { useEffect, useId, useState } from "react";
import { cn } from "@/lib/utils";
import { placeFrom, samePlace, written, type Place } from "../logic/geo";
import { calledSo, whereabouts } from "../logic/names";
import { focusRing } from "./components";

/** A place: "lat, lng", or the name of one nearby. What was chosen on the map is written here. */
export function PlaceInput({ testId, label, place, near, onPlace, onFocus, disabled, chosen, hint }: {
  testId: string; label: string; place: Place | null; near: Place; onPlace: (p: Place | null) => void; onFocus?: () => void; disabled?: boolean; /** The next click on the map is for this one. */ chosen?: boolean; hint: string;
}) {
  const id = useId();
  const [text, setText] = useState(place ? written(place) : "");
  const [left, setLeft] = useState(true);
  const typed = placeFrom(text) ?? calledSo(text, near);
  useEffect(() => {
    // Chosen elsewhere, on the map or by driving.
    if (!samePlace(place, typed) && (place || typed)) setText(place ? written(place) : "");
    // eslint-disable-next-line react-hooks/exhaustive-deps -- only when it was chosen: what is being typed is left alone
  }, [place?.lat, place?.lng]);
  const wrong = left && text.trim() !== "" && !typed;
  return (
    <div>
      <label htmlFor={id} className="flex items-baseline justify-between gap-3 font-semibold">{label}{chosen && <span className="text-sm font-normal text-muted-foreground">click the map to choose</span>}</label>
      <input id={id} data-testid={testId} value={text} disabled={disabled} autoComplete="off" spellCheck={false} placeholder="lat, lng" aria-describedby={`${id}-is`} aria-invalid={wrong || undefined}
        onFocus={() => (setLeft(false), onFocus?.())} onBlur={() => setLeft(true)}
        onChange={(e) => {
          setText(e.target.value);
          onPlace(placeFrom(e.target.value) ?? calledSo(e.target.value, near));
        }}
        className={cn(focusRing, "mt-1 h-11 w-full rounded border-2 bg-card px-3 tabular-nums placeholder:text-muted-foreground disabled:bg-muted", chosen ? "border-foreground" : "border-input", wrong && "border-error")} />
      <p id={`${id}-is`} className={cn("mt-1 text-sm", wrong ? "text-error" : "text-muted-foreground")}>{wrong ? "Type a latitude and a longitude, such as -26.2041, 28.0473, or a name from the map." : place ? whereabouts(place) : hint}</p>
    </div>
  );
}
