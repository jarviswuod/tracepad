import { useState, type FormEvent } from "react";
import { Link, Navigate } from "react-router-dom";
import { ApiError, NetworkError } from "../../api/auth";
import "./auth.css";
import { useAuth } from "./AuthContext";
import { useOnline } from "./useOnline";
import { existingPasswordError } from "./validate";
import { LogoMark } from "../../ui/Logo";

/** Asks for the password, deletes the account on the server, then logs out and wipes this device. */
export function DeleteAccountPage() {
  const { status, deleteAccount } = useAuth();
  const online = useOnline();
  const [password, setPassword] = useState("");
  const [fieldError, setFieldError] = useState<string | null>(null);
  const [failure, setFailure] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  // A guest has no account to delete. After a delete the status turns to guest too, which lands here.
  if (status === "guest") return <Navigate to="/home" replace />;
  if (status === "restoring") return null;

  async function onSubmit(event: FormEvent) {
    event.preventDefault();
    if (busy || !online) return;
    const problem = existingPasswordError(password);
    setFieldError(problem);
    setFailure(null);
    if (problem) return;
    setBusy(true);
    try {
      await deleteAccount(password);
    } catch (error) {
      if (error instanceof NetworkError)
        setFailure(
          "Can't reach Tracepad right now. Try again later. Nothing is lost.",
        );
      else if (error instanceof ApiError && error.code === "wrong_password")
        setFailure("The password is wrong.");
      else if (error instanceof ApiError && error.status === 401)
        setFailure("Please log in again, then delete the account.");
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
        <h2 id="auth-title">Delete your account</h2>
        <p className="auth-hint">
          Your account will be marked as deleted, and you will be logged out here
          and on your other devices. Notes on this device are removed. Enter your
          password to confirm.
        </p>
        {failure ? (
          <p className="auth-error" role="alert">
            {failure}
          </p>
        ) : null}
        <label htmlFor="delete-password">Password</label>
        <input
          id="delete-password"
          type="password"
          autoComplete="current-password"
          value={password}
          aria-invalid={fieldError != null}
          aria-describedby={fieldError ? "delete-password-error" : undefined}
          onChange={(event) => setPassword(event.target.value)}
        />
        {fieldError ? (
          <p id="delete-password-error" className="auth-field-error">
            {fieldError}
          </p>
        ) : null}
        <button type="submit" disabled={busy || !online}>
          Delete account
        </button>
        {online ? null : (
          <p className="auth-hint">Deleting an account needs internet.</p>
        )}
        <p className="auth-footer">
          <Link to="/home">Cancel</Link>
        </p>
      </form>
    </div>
  );
}
