/** Same rule as the server and contract/openapi.yaml: something@something.something, no spaces. */
const EMAIL = /^[^@\s]+@[^@\s]+\.[^@\s]+$/;
const MIN_PASSWORD = 8;
/** BCrypt reads only the first 72 bytes, so the server refuses more. */
const MAX_PASSWORD_BYTES = 72;
export function emailError(email: string): string | null {
  const value = email.trim();
  if (value === "") return "Enter an email address.";
  if (value.length > 254 || !EMAIL.test(value))
    return "Enter a valid email address.";
  return null;
}
export function newPasswordError(password: string): string | null {
  if (password.length < MIN_PASSWORD)
    return "Password must be at least 8 characters.";
  if (new TextEncoder().encode(password).length > MAX_PASSWORD_BYTES)
    return "Password must be at most 72 bytes.";
  return null;
}
export function existingPasswordError(password: string): string | null {
  return password === "" ? "Enter your password." : null;
}
