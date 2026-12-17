import { useState, type FormEvent, type ReactNode } from "react";
import { ApiError, NetworkError } from "../../api/auth";
import "./auth.css";
export type FieldErrors = { email: string | null; password: string | null };
/** The shared form: email and password, checks before anything is sent, and one place for the answer. */
export function AuthForm({
  title,
  submitLabel,
  passwordAutoComplete,
  check,
  submit,
  describeError,
  disabledReason,
  notice,
  footer,
}: {
  title: string;
  submitLabel: string;
  passwordAutoComplete: "new-password" | "current-password";
  check: (email: string, password: string) => FieldErrors;
  submit: (email: string, password: string) => Promise<void>;
  describeError: (error: ApiError) => ReactNode;
  /** When set, the button is disabled and this text says why. */
  disabledReason?: string | null;
  notice?: ReactNode;
  footer: ReactNode;
}) {
  const [email, setEmail] = useState("");
  const [password, setPassword] = useState("");
  const [errors, setErrors] = useState<FieldErrors>({
    email: null,
    password: null,
  });
  const [failure, setFailure] = useState<ReactNode>(null);
  const [busy, setBusy] = useState(false);
  async function onSubmit(event: FormEvent) {
    event.preventDefault();
    if (busy || disabledReason) return;
    const found = check(email, password);
    setErrors(found);
    setFailure(null);
    if (found.email || found.password) return;
    setBusy(true);
    try {
      await submit(email, password);
    } catch (error) {
      if (error instanceof NetworkError) {
        setFailure(
          "Can't reach Tracepad right now. Try again later. Nothing is lost.",
        );
      } else if (error instanceof ApiError) {
        setFailure(describeError(error));
      } else {
        setFailure("Something went wrong. Try again.");
      }
      setBusy(false);
    }
  }
  return (
    <form
      className="auth-form"
      onSubmit={onSubmit}
      noValidate
      aria-labelledby="auth-title"
    >
      <h2 id="auth-title">{title}</h2>
      {notice}
      {failure ? (
        <p className="auth-error" role="alert">
          {failure}
        </p>
      ) : null}
      <label htmlFor="auth-email">Email</label>
      <input
        id="auth-email"
        type="email"
        autoComplete="email"
        value={email}
        aria-invalid={errors.email != null}
        aria-describedby={errors.email ? "auth-email-error" : undefined}
        onChange={(event) => setEmail(event.target.value)}
      />
      {errors.email ? (
        <p id="auth-email-error" className="auth-field-error">
          {errors.email}
        </p>
      ) : null}
      <label htmlFor="auth-password">Password</label>
      <input
        id="auth-password"
        type="password"
        autoComplete={passwordAutoComplete}
        value={password}
        aria-invalid={errors.password != null}
        aria-describedby={errors.password ? "auth-password-error" : undefined}
        onChange={(event) => setPassword(event.target.value)}
      />
      {errors.password ? (
        <p id="auth-password-error" className="auth-field-error">
          {errors.password}
        </p>
      ) : null}
      <button type="submit" disabled={busy || Boolean(disabledReason)}>
        {submitLabel}
      </button>
      {disabledReason ? <p className="auth-hint">{disabledReason}</p> : null}
      <p className="auth-footer">{footer}</p>
    </form>
  );
}
