import { useState, type FormEvent } from "react";
import { Link, useSearchParams } from "react-router-dom";
import { ApiError, confirmPasswordReset, NetworkError } from "../../api/auth";
import "./auth.css";
import { useOnline } from "./useOnline";
import { newPasswordError } from "./validate";
import { LogoMark } from "../../ui/Logo";

/** Opened from the emailed link, `/reset-password?token=...`. Sets the new password. */
export function ResetPasswordPage() {
  const [params] = useSearchParams();
  const token = params.get("token") ?? "";
  const online = useOnline();
  const [password, setPassword] = useState("");
  const [fieldError, setFieldError] = useState<string | null>(null);
  const [failure, setFailure] = useState<string | null>(null);
  const [expired, setExpired] = useState(false);
  const [done, setDone] = useState(false);
  const [busy, setBusy] = useState(false);

  async function onSubmit(event: FormEvent) {
    event.preventDefault();
    if (busy || !online) return;
    const problem = newPasswordError(password);
    setFieldError(problem);
    setFailure(null);
    if (problem) return;
    setBusy(true);
    try {
      await confirmPasswordReset(token, password);
      setDone(true);
    } catch (error) {
      if (error instanceof NetworkError)
        setFailure(
          "Can't reach Tracepad right now. Try again later. Nothing is lost.",
        );
      else if (error instanceof ApiError && error.code === "invalid_token")
        setExpired(true);
      else if (error instanceof ApiError) setFailure(error.message);
      else setFailure("Something went wrong. Try again.");
      setBusy(false);
    }
  }

  const sendNew = <Link to="/forgot-password">Send a new link</Link>;

  return (
    <div className="auth-page">
      <LogoMark size={48} className="auth-logo" />
      <form
        className="auth-form"
        onSubmit={onSubmit}
        noValidate
        aria-labelledby="auth-title"
      >
        <h2 id="auth-title">Choose a new password</h2>
        {done ? (
          <p className="auth-hint" role="status">
            Your password is changed and every device is logged out.{" "}
            <Link to="/login">Log in</Link> with the new password.
          </p>
        ) : token === "" ? (
          <p className="auth-error" role="alert">
            This reset link is not complete. {sendNew}
          </p>
        ) : expired ? (
          <p className="auth-error" role="alert">
            This reset link has expired or was already used. {sendNew}
          </p>
        ) : (
          <>
            {failure ? (
              <p className="auth-error" role="alert">
                {failure}
              </p>
            ) : null}
            <label htmlFor="reset-password">New password</label>
            <input
              id="reset-password"
              type="password"
              autoComplete="new-password"
              value={password}
              aria-invalid={fieldError != null}
              aria-describedby={fieldError ? "reset-password-error" : undefined}
              onChange={(event) => setPassword(event.target.value)}
            />
            {fieldError ? (
              <p id="reset-password-error" className="auth-field-error">
                {fieldError}
              </p>
            ) : null}
            <button type="submit" disabled={busy || !online}>
              Set new password
            </button>
            {online ? null : (
              <p className="auth-hint">Resetting a password needs internet.</p>
            )}
          </>
        )}
      </form>
    </div>
  );
}
