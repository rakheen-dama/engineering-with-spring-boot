import { useState } from "react";
import { ApiError, post } from "./api";
import { useApp } from "./context";
import type { Env, RunningApp } from "./types";

const where = (r: { id: string; env: Env }) => `${r.id} (${r.env})`;

/**
 * Start, Stop, Reset and the cluster's Start/Stop. A start while another app runs asks first ("it will be stopped
 * first"); only a confirmed start sends replace=true. The dashboard enforces the same rule (409 without replace), so a
 * state the page hadn't seen yet ends in the same dialog.
 */
export function useActions() {
  const { state, refresh, setOpenAction, ask } = useApp();
  const [error, setError] = useState<unknown>(null);

  async function run(path: string, body: unknown) {
    setError(null);
    try {
      const { actionId } = await post<{ actionId: string }>(path, body);
      setOpenAction(actionId);
      await refresh();
    } catch (e) {
      setError(e);
      throw e;
    }
  }

  function confirmReplace(id: string, env: Env, running: string[], build: boolean) {
    ask({
      title: `Start ${id} on ${env}?`,
      body: (
        <>
          <p>
            <strong data-testid="confirm-running">{running.join(", ")}</strong> {running.length > 1 ? "are" : "is"} running.
            {" "}Only one showcase app runs at a time, so it will be stopped first.
          </p>
        </>
      ),
      confirm: "Stop it and start",
      onConfirm: () => {
        run(`/api/apps/${id}/start`, { env, replace: true, build }).catch(() => {});
      },
    });
  }

  async function start(id: string, env: Env, build: boolean) {
    const others = (state?.running ?? []).filter((r: RunningApp) => !(r.id === id && r.env === env));
    if (others.length > 0) {
      confirmReplace(id, env, others.map(where), build);
      return;
    }
    try {
      await run(`/api/apps/${id}/start`, { env, replace: false, build });
    } catch (e) {
      if (e instanceof ApiError && e.status === 409 && e.problem.running) {
        setError(null);
        confirmReplace(id, env, e.problem.running, build);
      }
    }
  }

  function stop(id: string, env: Env) {
    ask({
      title: `Stop ${id} (${env})?`,
      body: <p>{env === "local" ? "Runs run.sh down: its containers stop; its data stays." : "Runs deploy/k3d.sh down: both charts are uninstalled; the cluster stays."}</p>,
      confirm: "Stop",
      onConfirm: () => {
        run(`/api/apps/${id}/stop`, { env }).catch(() => {});
      },
    });
  }

  function reset(id: string, env: Env) {
    ask({
      title: `Reset ${id} (${env})?`,
      body: <p>{env === "local" ? "Stops it and deletes its volumes: every database and topic starts empty." : "Uninstalls it and deletes its namespace: its data and Secrets go too."}</p>,
      confirm: "Delete its data",
      destructive: true,
      typeToConfirm: id,
      onConfirm: () => {
        run(`/api/apps/${id}/reset`, { env }).catch(() => {});
      },
    });
  }

  function platform(up: boolean) {
    if (up) {
      run("/api/platform/up", {}).catch(() => {});
      return;
    }
    ask({
      title: "Stop the k3d cluster?",
      body: <p>Runs k3d/platform.sh down: the cluster stops and keeps its data. Start it again from here or with platform.sh up.</p>,
      confirm: "Stop the cluster",
      onConfirm: () => {
        run("/api/platform/down", {}).catch(() => {});
      },
    });
  }

  return { start, stop, reset, platform, error, clearError: () => setError(null) };
}
