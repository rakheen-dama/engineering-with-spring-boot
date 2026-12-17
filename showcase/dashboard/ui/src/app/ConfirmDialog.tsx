import { useState } from "react";
import {
  AlertDialog,
  AlertDialogAction,
  AlertDialogCancel,
  AlertDialogContent,
  AlertDialogDescription,
  AlertDialogFooter,
  AlertDialogHeader,
  AlertDialogTitle,
} from "@/components/ui/alert-dialog";
import { Input } from "@/components/ui/input";
import { useApp } from "./context";

/** The one confirm dialog: Start that replaces a running app, Stop, Reset (type the id), Stop cluster. */
export function ConfirmDialog() {
  const { confirm, ask } = useApp();
  const [typed, setTyped] = useState("");
  const open = confirm !== null;
  const ready = !confirm?.typeToConfirm || typed === confirm.typeToConfirm;

  return (
    <AlertDialog
      open={open}
      onOpenChange={(o) => {
        if (!o) {
          ask(null);
          setTyped("");
        }
      }}
    >
      {confirm && (
        <AlertDialogContent data-testid="confirm-dialog">
          <AlertDialogHeader>
            <AlertDialogTitle>{confirm.title}</AlertDialogTitle>
            <AlertDialogDescription asChild>
              <div data-testid="confirm-body" className="space-y-2 text-sm text-muted-foreground">{confirm.body}</div>
            </AlertDialogDescription>
          </AlertDialogHeader>
          {confirm.typeToConfirm && (
            <label className="block space-y-1 text-sm">
              <span>
                Type <code className="font-mono">{confirm.typeToConfirm}</code> to confirm
              </span>
              <Input data-testid="confirm-type" value={typed} onChange={(e) => setTyped(e.target.value)} autoFocus />
            </label>
          )}
          <AlertDialogFooter>
            <AlertDialogCancel data-testid="confirm-cancel">Cancel</AlertDialogCancel>
            <AlertDialogAction
              data-testid="confirm-ok"
              variant={confirm.destructive ? "destructive" : "default"}
              disabled={!ready}
              onClick={() => {
                const run = confirm.onConfirm;
                ask(null);
                setTyped("");
                run();
              }}
            >
              {confirm.confirm}
            </AlertDialogAction>
          </AlertDialogFooter>
        </AlertDialogContent>
      )}
    </AlertDialog>
  );
}
