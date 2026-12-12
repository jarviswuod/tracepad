import { useState, type FormEvent } from "react";
import { Link } from "react-router-dom";
import { ApiError, NetworkError, requestPasswordReset } from "../../api/auth";
import "./auth.css";
import { useOnline } from "./useOnline";
import { emailError } from "./validate";
import { LogoMark } from "../../ui/Logo";

/** Asks for the reset email. The answer is the same whether or not the email has an account. */
export function ForgotPasswordPage() {
  const online = useOnline();
  const [email, setEmail] = useState("");
  const [fieldError, setFieldError] = useState<string | null>(null);
  const [failure, setFailure] = useState<string | null>(null);
  const [sent, setSent] = useState(false);
  const [busy, setBusy] = useState(false);

  async function onSubmit(event: FormEvent) {
    event.preventDefault();
    if (busy || !online) return;
    const problem = emailError(email);
    setFieldError(problem);
    setFailure(null);
    if (problem) return;
    setBusy(true);
    try {
      await requestPasswordReset(email.trim());
      setSent(true);
    } catch (error) {
      if (error instanceof NetworkError)
        setFailure(
          "Can't reach Tracepad right now. Try again later. Nothing is lost.",
        );
      else if (error instanceof ApiError) setFailure(error.message);
      else setFailure("Something went wrong. Try again.");
      setBusy(false);
    }
  }

  return (
    <div className="auth-page">
      <LogoMark size={48} className="auth-logo" />
      <form
        className="auth-form"
        onSubmit={onSubmit}
        noValidate
        aria-labelledby="auth-title"
      >
        <h2 id="auth-title">Forgot your password?</h2>
        {sent ? (
          <p className="auth-hint" role="status">
            If that email has an account, we sent a link to it. The link works
            once and expires in an hour.
          </p>
        ) : (
          <>
            <p className="auth-hint">
              Enter your email and we'll send a link to choose a new password.
              Setting a new password logs you out on every device.
            </p>
            {failure ? (
              <p className="auth-error" role="alert">
                {failure}
              </p>
            ) : null}
            <label htmlFor="forgot-email">Email</label>
            <input
              id="forgot-email"
              type="email"
              autoComplete="email"
              value={email}
              aria-invalid={fieldError != null}
              aria-describedby={fieldError ? "forgot-email-error" : undefined}
              onChange={(event) => setEmail(event.target.value)}
            />
            {fieldError ? (
              <p id="forgot-email-error" className="auth-field-error">
                {fieldError}
              </p>
            ) : null}
            <button type="submit" disabled={busy || !online}>
              Send link
            </button>
            {online ? null : (
              <p className="auth-hint">Resetting a password needs internet.</p>
            )}
          </>
        )}
        <p className="auth-footer">
          <Link to="/login">Back to log in</Link>
        </p>
      </form>
    </div>
  );
}
