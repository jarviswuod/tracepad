import { Link, Navigate, useNavigate } from "react-router-dom";
import { AuthForm } from "./AuthForm";
import { useAuth } from "./AuthContext";
import { emailError, existingPasswordError } from "./validate";
import { LogoMark } from "../../ui/Logo";
export function LoginPage() {
  const { status, login } = useAuth();
  const navigate = useNavigate();
  if (status === "signedIn") return <Navigate to="/home" replace />;
  return (
    <div className="auth-page">
      <LogoMark size={48} className="auth-logo" />
      <AuthForm
        title="Log in"
        submitLabel="Log in"
        passwordAutoComplete="current-password"
        check={(email, password) => ({
          email: emailError(email),
          password: existingPasswordError(password),
        })}
        submit={async (email, password) => {
          await login(email, password);
          navigate("/home", { replace: true });
        }}
        describeError={(error) => {
          if (error.status === 401) return "Email or password is wrong.";
          if (error.status === 429)
            return "Too many tries. Try again in a few minutes.";
          return error.message;
        }}
        notice={
          status === "expired" ? (
            <p className="auth-hint" role="status">
              Please log in again. Your unsent changes are kept and will upload
              after you log in.
            </p>
          ) : null
        }
        footer={
          <>
            New here? <Link to="/register">Create an account</Link>
            <br />
            <Link to="/forgot-password">Forgot password?</Link>
          </>
        }
      />
    </div>
  );
}
