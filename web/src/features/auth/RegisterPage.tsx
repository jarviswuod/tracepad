import { Link, Navigate, useNavigate } from "react-router-dom";
import { AuthForm } from "./AuthForm";
import { useAuth } from "./AuthContext";
import { emailError, newPasswordError } from "./validate";
import { useOnline } from "./useOnline";
import { LogoMark } from "../../ui/Logo";
export function RegisterPage() {
  const { status, register } = useAuth();
  const navigate = useNavigate();
  const online = useOnline();
  if (status === "signedIn") return <Navigate to="/home" replace />;
  return (
    <div className="auth-page">
      <LogoMark size={48} className="auth-logo" />
      <AuthForm
        title="Create your account"
        submitLabel="Create account"
        passwordAutoComplete="new-password"
        check={(email, password) => ({
          email: emailError(email),
          password: newPasswordError(password),
        })}
        submit={async (email, password) => {
          await register(email, password);
          navigate("/home", { replace: true });
        }}
        describeError={(error) =>
          error.code === "email_in_use" ? (
            <>
              That email already has an account.{" "}
              <Link to="/login">Log in?</Link>
            </>
          ) : (
            error.message
          )
        }
        disabledReason={online ? null : "Registering needs internet."}
        footer={
          <>
            Already have an account? <Link to="/login">Log in</Link>
          </>
        }
      />
    </div>
  );
}
