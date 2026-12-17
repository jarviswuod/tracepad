/// <reference types="node" />
import { readFileSync } from "node:fs";
import { resolve } from "node:path";
import { vi } from "vitest";
import type { OutboxRow } from "../domain/types";
import { camelKeys } from "../sync/wire";

// Loads contract/fixtures/*.json, the same files the server and Android tests use.
const fixtureDir = resolve(__dirname, "../../../contract/fixtures");

export type Exchange = {
  name: string;
  operation: "pushSync" | "pullSync";
  status: number;
  request: {
    body?: { device_id: string; rows: WireRow[] };
    query?: Record<string, string | number>;
  };
  response: { body: any };
};
export type WireRow = {
  id: string;
  entity_type: OutboxRow["entityType"];
  entity_id: string;
  op: OutboxRow["op"];
  payload: Record<string, unknown>;
  client_at: string;
};

export function loadExchanges(file: "push" | "pull" | "conflict"): Exchange[] {
  return JSON.parse(readFileSync(resolve(fixtureDir, `${file}.json`), "utf8"))
    .exchanges as Exchange[];
}

export function exchange(
  file: "push" | "pull" | "conflict",
  name: string,
): Exchange {
  const found = loadExchanges(file).find((item) => item.name === name);
  if (!found) throw new Error(`No fixture exchange "${name}"`);
  return found;
}

/** A pending outbox row as the app would have queued it for this wire row. */
export function outboxFromWire(row: WireRow): OutboxRow {
  return {
    id: row.id,
    userId: null,
    entityType: row.entity_type,
    entityId: row.entity_id,
    op: row.op,
    payload: camelKeys(row.payload),
    createdAt: row.client_at,
    status: "pending",
    attempts: 0,
    lastError: null,
  };
}

export type SeenRequest = {
  method: string;
  path: string;
  query: URLSearchParams;
  body: any;
};

export function problem(status: number, body: unknown): Response {
  return new Response(JSON.stringify(body), {
    status,
    headers: { "Content-Type": "application/problem+json" },
  });
}

export function json(status: number, body: unknown): Response {
  return new Response(JSON.stringify(body), {
    status,
    headers: { "Content-Type": "application/json" },
  });
}

/** Replaces fetch. The handler answers each request. Every request is recorded. */
export function stubServer(
  handler: (request: SeenRequest) => Response | Promise<Response>,
): SeenRequest[] {
  const seen: SeenRequest[] = [];
  vi.stubGlobal(
    "fetch",
    vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
      const url = new URL(String(input));
      const request: SeenRequest = {
        method: init?.method ?? "GET",
        path: url.pathname,
        query: url.searchParams,
        body: typeof init?.body === "string" ? JSON.parse(init.body) : null,
      };
      seen.push(request);
      return handler(request);
    }),
  );
  return seen;
}
