import { describe, expect, it, vi } from "vitest";
import {
  base64UrlToBytes,
  subscribeToPush,
  type PushManagerLike,
  type PushSubscriptionLike,
} from "./pushSubscription";

const KEY =
  "BEl62iUYgUivxIkv69yViEuiBIa-Ib9-SkvMeAtA3LFgDzkrxZJjSgSnfckjBJuBkr3qBUYIHBQFLXYp5Nksh8U";
const OTHER_KEY =
  "BOther-key_0123456789abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ01234567890ab";

function subscription(
  key: string,
  endpoint = "https://push.example.test/abc",
): PushSubscriptionLike {
  return {
    options: { applicationServerKey: base64UrlToBytes(key).buffer },
    toJSON: () => ({ endpoint, keys: { p256dh: "BP256", auth: "AUTH" } }),
    unsubscribe: vi.fn(async () => true),
  };
}

function manager(existing: PushSubscriptionLike | null) {
  const made = subscription(KEY, "https://push.example.test/new");
  const pushManager: PushManagerLike & { subscribe: ReturnType<typeof vi.fn> } =
    {
      getSubscription: async () => existing,
      subscribe: vi.fn(async () => made),
    };
  return pushManager;
}

describe("subscribing to the backup push", () => {
  it("decodes a base64url key with or without padding", () => {
    expect([...base64UrlToBytes("AQID")]).toEqual([1, 2, 3]);
    expect([...base64UrlToBytes("_-8")]).toEqual([255, 239]);
    expect([...base64UrlToBytes("_-8=")]).toEqual([255, 239]);
    expect(base64UrlToBytes(KEY)).toHaveLength(65);
  });

  it("subscribes with the server's key and sends the subscription for this device", async () => {
    const pushManager = manager(null);
    const save = vi.fn(async () => undefined);
    const result = await subscribeToPush({
      pushManager,
      deviceId: "device-1",
      fetchKey: async () => KEY,
      save,
    });
    expect(result).toBe("saved");
    expect(pushManager.subscribe).toHaveBeenCalledWith({
      userVisibleOnly: true,
      applicationServerKey: base64UrlToBytes(KEY),
    });
    expect(save).toHaveBeenCalledWith({
      device_id: "device-1",
      endpoint: "https://push.example.test/new",
      keys: { p256dh: "BP256", auth: "AUTH" },
    });
  });

  it("reuses a subscription made with the same key", async () => {
    const existing = subscription(KEY);
    const pushManager = manager(existing);
    const save = vi.fn(async () => undefined);
    await subscribeToPush({
      pushManager,
      deviceId: "device-1",
      fetchKey: async () => KEY,
      save,
    });
    expect(pushManager.subscribe).not.toHaveBeenCalled();
    expect(existing.unsubscribe).not.toHaveBeenCalled();
    expect(save).toHaveBeenCalledWith(
      expect.objectContaining({ endpoint: "https://push.example.test/abc" }),
    );
  });

  it("makes a new subscription when the server key changed", async () => {
    const existing = subscription(OTHER_KEY);
    const pushManager = manager(existing);
    const save = vi.fn(async () => undefined);
    await subscribeToPush({
      pushManager,
      deviceId: "device-1",
      fetchKey: async () => KEY,
      save,
    });
    expect(existing.unsubscribe).toHaveBeenCalled();
    expect(pushManager.subscribe).toHaveBeenCalled();
    expect(save).toHaveBeenCalledWith(
      expect.objectContaining({ endpoint: "https://push.example.test/new" }),
    );
  });

  it("does nothing when the server sends no pushes", async () => {
    const pushManager = manager(null);
    const save = vi.fn(async () => undefined);
    const result = await subscribeToPush({
      pushManager,
      deviceId: "device-1",
      fetchKey: async () => null,
      save,
    });
    expect(result).toBe("unavailable");
    expect(pushManager.subscribe).not.toHaveBeenCalled();
    expect(save).not.toHaveBeenCalled();
  });
});
