import { useState } from "react";
import { Input } from "@/components/ui/input";
import { Field } from "./components";
import { parseAmount, type Typed } from "./format";
import { cn } from "@/lib/utils";

/** An amount as somebody types it. The reason it can't be sent shows once they leave the field or try to send it. */
export function useAmount(least: number, start = "") {
  const [text, setText] = useState(start);
  const [judged, setJudged] = useState(false);
  const typed: Typed = parseAmount(text, least);
  return { text, setText, typed, problem: judged ? typed.problem : null, judge: () => setJudged(true) };
}

/** What was asked stays readable while it can't be changed. */
export const readOnly = "read-only:bg-muted";

export function AmountField({ id, amount, locked }: { id: string; amount: ReturnType<typeof useAmount>; locked: boolean }) {
  return (
    <Field id={id} label="Amount" problem={amount.problem}>
      {(aria) => (
        <Input
          {...aria}
          data-testid={id}
          inputMode="decimal"
          autoComplete="off"
          placeholder="0.00"
          className={cn("tabular-nums", readOnly)}
          readOnly={locked}
          value={amount.text}
          onChange={(e) => amount.setText(e.target.value)}
          onBlur={() => amount.text && amount.judge()}
        />
      )}
    </Field>
  );
}
