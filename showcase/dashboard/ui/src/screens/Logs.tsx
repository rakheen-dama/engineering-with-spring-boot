import { useEffect, useRef, useState } from "react";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { Section } from "@/app/components";
import { useApp } from "@/app/context";
import type { Env } from "@/app/types";

/** The running app's log tail (docker compose logs -f, or kubectl logs -f on k3d), with a service filter and pause. */
export function Logs({ id, env }: { id: string; env: Env }) {
  const { state } = useApp();
  const [service, setService] = useState("");
  const [applied, setApplied] = useState("");
  const [lines, setLines] = useState<string[]>([]);
  const [paused, setPaused] = useState(false);
  const [status, setStatus] = useState("connecting");
  const pausedRef = useRef(paused);
  pausedRef.current = paused;
  const box = useRef<HTMLPreElement>(null);
  const services = state?.running.find((r) => r.id === id && r.env === env)?.parts.map((p) => p.service).filter(Boolean) ?? [];

  useEffect(() => {
    setLines([]);
    setStatus("connecting");
    const query = new URLSearchParams({ env });
    if (applied) query.set("service", applied);
    const source = new EventSource(`/api/apps/${id}/logs/stream?${query}`);
    source.onopen = () => setStatus("following");
    source.addEventListener("line", (e) => {
      if (pausedRef.current) return;
      const { text } = JSON.parse((e as MessageEvent).data) as { text: string };
      setLines((l) => (l.length > 2000 ? [...l.slice(-1500), text] : [...l, text]));
    });
    source.addEventListener("end", () => {
      setStatus("ended");
      source.close();
    });
    source.onerror = () => {
      setStatus("disconnected");
      source.close();
    };
    return () => source.close();
  }, [id, env, applied]);

  useEffect(() => {
    if (!paused && box.current) box.current.scrollTop = box.current.scrollHeight;
  }, [lines, paused]);

  return (
    <Section
      title={`Logs: ${id} (${env})`}
      testId="logs"
      actions={
        <>
          <span className="text-xs text-muted-foreground" data-testid="logs-status">{status}</span>
          <a href="#/"><Button size="sm" variant="ghost">Back</Button></a>
        </>
      }
    >
      <form className="mb-2 flex items-center gap-2" onSubmit={(e) => { e.preventDefault(); setApplied(service.trim()); }}>
        <Input list="services" className="h-8 w-64" placeholder="all services" value={service} onChange={(e) => setService(e.target.value)} data-testid="logs-service" aria-label="service" />
        <datalist id="services">{[...new Set(services)].map((s) => <option key={s} value={s} />)}</datalist>
        <Button size="sm" variant="outline" type="submit">Filter</Button>
        <Button size="sm" variant="outline" type="button" onClick={() => setPaused((p) => !p)} data-testid="logs-pause">{paused ? "Resume" : "Pause"}</Button>
      </form>
      <pre ref={box} data-testid="logs-output" className="h-[60vh] overflow-auto rounded-md bg-muted/60 p-3 font-mono text-xs leading-relaxed whitespace-pre-wrap">
        {lines.join("\n")}
      </pre>
    </Section>
  );
}
