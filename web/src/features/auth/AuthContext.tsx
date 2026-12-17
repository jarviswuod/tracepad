import {
  createContext,
  useCallback,
  useContext,
  useEffect,
  useMemo,
  useState,
  type ReactNode,
} from "react";
import {
  ApiError,
  loginAccount,
  logoutAccount,
  NetworkError,
  refreshAccessToken,
  registerAccount,
  type AuthUser,
} from "../../api/auth";
import { deleteAccountRequest } from "../../api/account";
import {
  endSession,
  expireSession,
  markSession,
  onSessionExpired,
} from "../../api/session";
import type { TracepadDatabase } from "../../data/db";
import { ensureDeviceId } from "../../data/notes";
import {
  clearLocalData,
  getSignedInUserId,
  joinAccount,
  setSignedInUserId,
} from "../../data/session";
import { dropPushSubscription } from "../../sw/pushSubscription";
import { deviceNameFromUserAgent } from "./deviceName";
/**
 * guest: no account. restoring: checking the refresh cookie after a reload.
 * signedIn: has an account. expired: the refresh token was refused, so "Please log in again."
 */
export type AuthStatus = "guest" | "restoring" | "signedIn" | "expired";
type Auth = {
  status: AuthStatus;
  /** Null while offline after a reload, before the server has said who this is. */
  user: AuthUser | null;
  /** Changes on log out so screens holding local notes start over. */
  epoch: number;
  register: (email: string, password: string) => Promise<void>;
  login: (email: string, password: string) => Promise<void>;
  /** Revokes the refresh token and wipes this device. Callers warn about unsynced changes first. */
  logout: () => Promise<void>;
  /** Asks the server to delete the account, then logs out and wipes this device. */
  deleteAccount: (password: string) => Promise<void>;
};
const AuthContext = createContext<Auth | null>(null);
const OTHER_ACCOUNT = new ApiError(
  0,
  "other_account",
  "This device already holds another account. Log out first, then log in.",
);
export function AuthProvider({
  db,
  children,
}: {
  db: TracepadDatabase | null;
  children: ReactNode;
}) {
  const [status, setStatus] = useState<AuthStatus>("restoring");
  const [user, setUser] = useState<AuthUser | null>(null);
  const [epoch, setEpoch] = useState(0);
  useEffect(() => onSessionExpired(() => setStatus("expired")), []);
  // After a reload the access token is gone. A stored login asks the refresh cookie for a new one.
  useEffect(() => {
    if (db == null) return;
    let active = true;
    void (async () => {
      const userId = await getSignedInUserId(db);
      if (!active) return;
      if (userId == null) {
        setStatus("guest");
        return;
      }
      markSession();
      setStatus("restoring");
      try {
        const restored = await refreshAccessToken();
        if (!active) return;
        setUser(restored);
        setStatus("signedIn");
      } catch (error) {
        if (!active) return;
        // Offline or server down: keep working as this account.
        if (error instanceof NetworkError) setStatus("signedIn");
        // Refused: the notes and unsent changes stay, and the user is asked to log in again.
        else if (error instanceof ApiError && error.status === 401)
          expireSession();
        else if (!(error instanceof ApiError)) throw error;
      }
    })();
    return () => {
      active = false;
    };
  }, [db]);
  const signedIn = useCallback(
    async (
      database: TracepadDatabase,
      account: AuthUser,
      firstOnDevice: boolean,
    ) => {
      // First time here: guest notes join the account. Sync then pushes them and pulls the account's.
      if (firstOnDevice) await joinAccount(database, account.id);
      else await setSignedInUserId(database, account.id);
      setUser(account);
      setStatus("signedIn");
    },
    [],
  );
  const register = useCallback(
    async (email: string, password: string) => {
      if (db == null) throw new NetworkError();
      if ((await getSignedInUserId(db)) != null) throw OTHER_ACCOUNT;
      const account = await registerAccount({
        email: email.trim(),
        password,
        device_id: await ensureDeviceId(db),
        device_name: deviceNameFromUserAgent(navigator.userAgent),
        platform: "web",
      });
      await signedIn(db, account, true);
    },
    [db, signedIn],
  );
  const login = useCallback(
    async (email: string, password: string) => {
      if (db == null) throw new NetworkError();
      const existing = await getSignedInUserId(db);
      const account = await loginAccount({
        email: email.trim(),
        password,
        device_id: await ensureDeviceId(db),
        device_name: deviceNameFromUserAgent(navigator.userAgent),
        platform: "web",
      });
      if (existing != null && existing !== account.id) {
        // Two accounts on one device are not supported in v1. Undo this login.
        await logoutAccount();
        endSession();
        throw OTHER_ACCOUNT;
      }
      await signedIn(db, account, existing == null);
    },
    [db, signedIn],
  );
  const logout = useCallback(async () => {
    await logoutAccount();
    endSession();
    await dropPushSubscription();
    if (db) await clearLocalData(db);
    setUser(null);
    setStatus("guest");
    setEpoch((value) => value + 1);
  }, [db]);
  const deleteAccount = useCallback(
    async (password: string) => {
      try {
        await deleteAccountRequest(password);
      } catch (error) {
        // Already deleted elsewhere: the goal is reached, so this device logs out too.
        if (!(error instanceof ApiError && error.code === "account_deleted"))
          throw error;
      }
      endSession();
      await dropPushSubscription();
      if (db) await clearLocalData(db);
      setUser(null);
      setStatus("guest");
      setEpoch((value) => value + 1);
    },
    [db],
  );
  const value = useMemo(
    () => ({ status, user, epoch, register, login, logout, deleteAccount }),
    [status, user, epoch, register, login, logout, deleteAccount],
  );
  return <AuthContext.Provider value={value}>{children}</AuthContext.Provider>;
}
const GUEST: Auth = {
  status: "guest",
  user: null,
  epoch: 0,
  register: () => Promise.reject(new NetworkError()),
  login: () => Promise.reject(new NetworkError()),
  logout: () => Promise.resolve(),
  deleteAccount: () => Promise.reject(new NetworkError()),
};
/** Without a provider the app acts as a guest and the actions do nothing. */
export function useAuth(): Auth {
  return useContext(AuthContext) ?? GUEST;
}
