import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { API_URL, loginAccount } from "./auth";
import { apiFetch } from "./http";
import {
  endSession,
  markSession,
  onSessionExpired,
  setAccessToken,
} from "./session";
type Reply = Response | Error;
const calls: { url: string; auth: string | null }[] = [];
function mockFetch(replies: Record<string, Reply[]>) {
  const fetchMock = vi.fn(
    async (input: RequestInfo | URL, init?: RequestInit) => {
      const url = String(input).replace(API_URL, "");
      calls.push({
        url,
        auth: new Headers(init?.headers).get("Authorization"),
      });
      const reply = replies[url]?.shift();
      if (reply == null) throw new Error(`unexpected ${url}`);
      if (reply instanceof Error) throw reply;
      return reply;
    },
  );
  vi.stubGlobal("fetch", fetchMock);
  return fetchMock;
}
const json = (status: number, body: unknown) =>
  new Response(JSON.stringify(body), {
    status,
    headers: { "Content-Type": "application/json" },
  });
const authBody = (token: string) => ({
  access_token: token,
  expires_in: 900,
  user: { id: "u1", email: "ada@example.com" },
});
beforeEach(() => {
  calls.length = 0;
  endSession();
});
afterEach(() => {
  vi.unstubAllGlobals();
  endSession();
});
describe("quiet refresh", () => {
  it("repeats a request with a new token after a 401, once", async () => {
    setAccessToken("old", 900);
    mockFetch({
      "/notes": [
        json(401, { code: "unauthorized", message: "Sign in again." }),
        json(200, { ok: true }),
      ],
      "/auth/refresh": [json(200, authBody("new"))],
    });
    const response = await apiFetch("/notes");
    expect(response.status).toBe(200);
    expect(calls).toEqual([
      { url: "/notes", auth: "Bearer old" },
      { url: "/auth/refresh", auth: null },
      { url: "/notes", auth: "Bearer new" },
    ]);
  });
  it("shares one refresh between requests that fail together", async () => {
    setAccessToken("old", 900);
    const fetchMock = mockFetch({
      "/a": [json(401, {}), json(200, {})],
      "/b": [json(401, {}), json(200, {})],
      "/auth/refresh": [json(200, authBody("new"))],
    });
    const [a, b] = await Promise.all([apiFetch("/a"), apiFetch("/b")]);
    expect([a.status, b.status]).toEqual([200, 200]);
    expect(
      fetchMock.mock.calls.filter(([url]) =>
        String(url).endsWith("/auth/refresh"),
      ),
    ).toHaveLength(1);
  });
  it("renews first when the token is missing after a reload", async () => {
    markSession();
    mockFetch({
      "/auth/refresh": [json(200, authBody("fresh"))],
      "/notes": [json(200, {})],
    });
    await apiFetch("/notes");
    expect(calls.map((c) => c.url)).toEqual(["/auth/refresh", "/notes"]);
    expect(calls[1].auth).toBe("Bearer fresh");
  });
  it("renews first when the token is about to expire", async () => {
    setAccessToken("stale", 10);
    mockFetch({
      "/auth/refresh": [json(200, authBody("fresh"))],
      "/notes": [json(200, {})],
    });
    await apiFetch("/notes");
    expect(calls[1].auth).toBe("Bearer fresh");
  });
  it("ends the session and returns the 401 when the refresh token is refused", async () => {
    setAccessToken("old", 900);
    const expired = vi.fn();
    const off = onSessionExpired(expired);
    mockFetch({
      "/notes": [json(401, {})],
      "/auth/refresh": [
        json(401, { code: "invalid_token", message: "Please log in again." }),
      ],
    });
    const response = await apiFetch("/notes");
    off();
    expect(response.status).toBe(401);
    expect(expired).toHaveBeenCalledTimes(1);
  });
  it("keeps the session when the refresh cannot reach the server", async () => {
    setAccessToken("old", 900);
    const expired = vi.fn();
    const off = onSessionExpired(expired);
    mockFetch({
      "/notes": [json(401, {})],
      "/auth/refresh": [new TypeError("offline")],
    });
    const response = await apiFetch("/notes");
    off();
    expect(response.status).toBe(401);
    expect(expired).not.toHaveBeenCalled();
  });
  it("does not try to refresh for a guest", async () => {
    mockFetch({ "/notes": [json(401, {})] });
    const response = await apiFetch("/notes");
    expect(response.status).toBe(401);
    expect(calls.map((c) => c.url)).toEqual(["/notes"]);
  });
});
describe("access token storage", () => {
  it("stays in memory only", async () => {
    mockFetch({ "/auth/login": [json(200, authBody("secret-access-token"))] });
    await loginAccount({
      email: "a@b.co",
      password: "x",
      device_id: "d",
      device_name: "n",
      platform: "web",
    });
    const stored =
      JSON.stringify({ ...localStorage }) +
      JSON.stringify({ ...sessionStorage });
    expect(stored).not.toContain("secret-access-token");
  });
  it("sends the cookie with credentials", async () => {
    const fetchMock = mockFetch({ "/auth/login": [json(200, authBody("t"))] });
    await loginAccount({
      email: "a@b.co",
      password: "x",
      device_id: "d",
      device_name: "n",
      platform: "web",
    });
    expect(fetchMock.mock.calls[0][1]?.credentials).toBe("include");
  });
});
