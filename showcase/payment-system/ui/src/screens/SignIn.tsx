import { useEffect, useRef, useState } from "react";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import { ApiError } from "@/app/api";
import { ErrorBanner } from "@/app/components";
import { useAction } from "@/app/context";

// Three seeded accounts; run.sh prints their passwords. Production puts the company's identity provider here.

export function SignInScreen({ expired, signIn }: { expired: boolean; signIn: (username: string, password: string) => Promise<void> }) {
  const [username, setUsername] = useState("");
  const [password, setPassword] = useState("");
  const { busy, error, run } = useAction();
  const first = useRef<HTMLInputElement>(null);
  useEffect(() => first.current?.focus(), []);
  const code = error instanceof ApiError ? error.code : undefined;
  const wrong = code === "bad-credentials";
  const refusal = wrong ? "The user name or the password is wrong." : code === "too-many-attempts" ? "Too many tries for this user name. Wait a minute, then try again." : null;

  return (
    <main className="mx-auto max-w-sm px-4 py-16">
      <h1 className="text-xl font-semibold">Sign in to Copperbell</h1>
      <p className="mt-1 text-sm text-muted-foreground">Card payments for small online shops.</p>
      {expired && (
        <p role="status" data-testid="session-expired" className="mt-4 rounded-md border border-info/40 bg-info/10 px-3 py-2 text-sm">
          Your session has ended. Sign in again to go on.
        </p>
      )}
      <form
        data-testid="sign-in-form"
        className="mt-6 space-y-4 rounded-lg border bg-card p-4"
        onSubmit={(e) => {
          e.preventDefault();
          run(async () => {
            try {
              await signIn(username.trim(), password);
            } catch (failure) {
              setPassword("");
              throw failure;
            }
          });
        }}
      >
        <div className="space-y-1.5">
          <Label htmlFor="username">User name</Label>
          <Input ref={first} id="username" data-testid="username" autoComplete="username" autoCapitalize="none" spellCheck={false} maxLength={64} required aria-invalid={wrong} value={username} onChange={(e) => setUsername(e.target.value)} />
        </div>
        <div className="space-y-1.5">
          <Label htmlFor="password">Password</Label>
          <Input id="password" data-testid="password" type="password" autoComplete="current-password" maxLength={128} required aria-invalid={wrong} value={password} onChange={(e) => setPassword(e.target.value)} />
        </div>
        {refusal ? (
          <p role="alert" data-testid="sign-in-error" className="text-sm text-error">{refusal}</p>
        ) : (
          <ErrorBanner error={error} testId="sign-in-error" />
        )}
        <Button type="submit" className="w-full" data-testid="sign-in" disabled={busy}>{busy ? "Signing in…" : "Sign in"}</Button>
      </form>
      <p className="mt-4 text-xs text-muted-foreground">
        Accounts: <code>demo</code> and <code>other</code> are shops, <code>operator</code> is Copperbell's finance. <code>run.sh up</code> prints their passwords.
      </p>
    </main>
  );
}
