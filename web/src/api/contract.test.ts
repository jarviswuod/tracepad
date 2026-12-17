// @vitest-environment node
/// <reference types="node" />
import { readdirSync, readFileSync } from "node:fs";
import { resolve } from "node:path";
import Ajv2020 from "ajv/dist/2020";
import type { ValidateFunction } from "ajv/dist/2020";
import { describe, expect, it } from "vitest";
import { parse } from "yaml";

// Validates contract/openapi.yaml and every contract/fixtures/*.json against it.
// The server test (ContractFixturesTest.java) does the same, so both sides fail when a field changes.

const contractDir = resolve(__dirname, "../../../contract");

type Json = Record<string, any>;
const spec = parse(
  readFileSync(resolve(contractDir, "openapi.yaml"), "utf8"),
) as Json;

const ajv = new Ajv2020({ strict: false, allErrors: true });
ajv.addFormat(
  "uuid",
  /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i,
);
ajv.addFormat(
  "date-time",
  /^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}(\.\d+)?(Z|[+-]\d{2}:\d{2})$/,
);
ajv.addFormat("email", /^[^@\s]+@[^@\s]+\.[^@\s]+$/);

function schemaRef(schema: Json): Json {
  return { ...schema, components: spec.components };
}

const compiled = new Map<string, ValidateFunction>();
function validatorFor(schema: Json, key: string): ValidateFunction {
  let v = compiled.get(key);
  if (!v) {
    v = ajv.compile(schemaRef(schema));
    compiled.set(key, v);
  }
  return v;
}

function named(name: string): ValidateFunction {
  return validatorFor(
    { $ref: `#/components/schemas/${name}` },
    `schema:${name}`,
  );
}

function errors(v: ValidateFunction): string {
  return JSON.stringify(v.errors, null, 2);
}

function findOperation(operationId: string): {
  path: string;
  method: string;
  op: Json;
} {
  for (const [path, item] of Object.entries<Json>(spec.paths)) {
    for (const [method, op] of Object.entries<Json>(item)) {
      if (op.operationId === operationId) return { path, method, op };
    }
  }
  throw new Error(`No operation ${operationId} in openapi.yaml`);
}

/** Resolves a `$ref` of the form `#/components/...` one level. */
function deref(node: Json): Json {
  if (node && typeof node.$ref === "string") {
    return node.$ref
      .replace("#/", "")
      .split("/")
      .reduce((acc: Json, part: string) => acc[part], spec);
  }
  return node;
}

function responseSchema(op: Json, status: number): Json {
  const response = deref(op.responses[String(status)]);
  if (!response)
    throw new Error(`${op.operationId} documents no ${status} response`);
  // Success bodies are application/json. Error bodies are application/problem+json.
  const content =
    response.content["application/json"] ??
    response.content["application/problem+json"];
  return content.schema;
}

describe("openapi.yaml", () => {
  it("is OpenAPI 3.1 and documents every endpoint", () => {
    expect(spec.openapi).toMatch(/^3\.1/);
    const operations = Object.entries<Json>(spec.paths).flatMap(
      ([path, item]) =>
        Object.keys(item).map((method) => `${method.toUpperCase()} ${path}`),
    );
    expect(operations.sort()).toEqual(
      [
        "POST /auth/register",
        "POST /auth/login",
        "POST /auth/refresh",
        "POST /auth/logout",
        "POST /auth/password-reset/request",
        "POST /auth/password-reset/confirm",
        "POST /account/delete",
        "POST /sync/push",
        "GET /sync/pull",
        "GET /push/vapid-key",
        "POST /push/subscriptions",
      ].sort(),
    );
  });

  it("documents 409 for a taken email and 410 for a bookmark that is too old", () => {
    expect(Object.keys(findOperation("register").op.responses)).toContain(
      "409",
    );
    const pull = findOperation("pullSync").op;
    expect(pull.responses["410"].description).toMatch(/bookmark is too old/);
    expect(spec.components.schemas.Error.properties.code.enum).toEqual(
      expect.arrayContaining(["email_in_use", "bookmark_too_old"]),
    );
  });

  it("compiles every schema", () => {
    for (const name of Object.keys(spec.components.schemas)) {
      expect(() => named(name), name).not.toThrow();
    }
  });

  it("validates every documented error example against Error", () => {
    const error = named("Error");
    const examples: Json[] = [];
    for (const item of Object.values<Json>(spec.paths)) {
      for (const op of Object.values<Json>(item)) {
        for (const response of Object.values<Json>(op.responses)) {
          const example =
            deref(response).content?.["application/problem+json"]?.example;
          if (example) examples.push(example);
        }
      }
    }
    expect(examples.length).toBeGreaterThan(5);
    for (const example of examples) {
      expect(error(example), errors(error)).toBe(true);
    }
  });
});

describe("auth schemas", () => {
  const device = {
    device_id: "11111111-1111-4111-8111-111111111111",
    device_name: "Laptop",
    platform: "web",
  };

  it("accepts a valid register request and rejects a short password", () => {
    const v = named("RegisterRequest");
    expect(
      v({ ...device, email: "amina@example.com", password: "longenough" }),
      errors(v),
    ).toBe(true);
    expect(
      v({ ...device, email: "amina@example.com", password: "short" }),
    ).toBe(false);
    expect(
      v({ ...device, email: "not-an-email", password: "longenough" }),
    ).toBe(false);
    expect(
      v({
        ...device,
        platform: "ios",
        email: "a@b.co",
        password: "longenough",
      }),
    ).toBe(false);
  });

  it("accepts a valid login request and auth response", () => {
    const login = named("LoginRequest");
    expect(
      login({ ...device, email: "amina@example.com", password: "x" }),
      errors(login),
    ).toBe(true);
    const auth = named("AuthResponse");
    const body = {
      access_token: "token",
      expires_in: 900,
      user: {
        id: "22222222-2222-4222-8222-222222222222",
        email: "amina@example.com",
      },
    };
    expect(auth(body), errors(auth)).toBe(true);
    expect(auth({ ...body, expires_in: undefined })).toBe(false);
  });

  it("checks the reset and delete bodies", () => {
    expect(named("PasswordResetRequest")({ email: "a@b.co" })).toBe(true);
    expect(
      named("PasswordResetConfirmRequest")({
        token: "t",
        new_password: "longenough",
      }),
    ).toBe(true);
    expect(
      named("PasswordResetConfirmRequest")({
        token: "t",
        new_password: "short",
      }),
    ).toBe(false);
    expect(named("DeleteAccountRequest")({ password: "pw" })).toBe(true);
    expect(named("DeleteAccountRequest")({})).toBe(false);
  });
});

describe("sync schemas catch wrong field names", () => {
  const fixture = JSON.parse(
    readFileSync(resolve(contractDir, "fixtures/push.json"), "utf8"),
  );
  const rows = fixture.exchanges[0].request.body.rows as Json[];

  it("rejects a payload with a misspelled field", () => {
    const v = named("PushRow");
    const note = rows.find((r) => r.entity_type === "note")!;
    expect(v(note), errors(v)).toBe(true);
    expect(v({ ...note, payload: { ...note.payload, isPinned: true } })).toBe(
      false,
    );
  });

  it("rejects a payload for the wrong entity type", () => {
    const v = named("PushRow");
    const version = rows.find((r) => r.entity_type === "version")!;
    expect(v({ ...version, entity_type: "label" })).toBe(false);
  });

  it("rejects more than 100 rows", () => {
    const v = named("PushRequest");
    const many = Array.from({ length: 101 }, () => rows[0]);
    expect(v({ device_id: rows[0].payload.device_id, rows: many })).toBe(false);
  });
});

describe("fixtures", () => {
  const dir = resolve(contractDir, "fixtures");
  const files = readdirSync(dir)
    .filter((f) => f.endsWith(".json"))
    .sort();

  it("includes push, pull and conflict", () => {
    expect(files).toEqual(
      expect.arrayContaining(["push.json", "pull.json", "conflict.json"]),
    );
  });

  for (const file of files) {
    describe(file, () => {
      const fixture = JSON.parse(readFileSync(resolve(dir, file), "utf8"));

      it("has exchanges", () => {
        expect(fixture.exchanges.length).toBeGreaterThan(0);
      });

      for (const exchange of fixture.exchanges as Json[]) {
        it(`${exchange.name} matches ${exchange.operation}`, () => {
          const { op } = findOperation(exchange.operation);

          if (exchange.request.body !== undefined) {
            const schema = op.requestBody.content["application/json"].schema;
            const v = validatorFor(schema, `${op.operationId}:request`);
            expect(v(exchange.request.body), errors(v)).toBe(true);
          }

          if (exchange.request.query !== undefined) {
            const params = (op.parameters as Json[]).filter(
              (p) => p.in === "query",
            );
            for (const p of params.filter((p) => p.required)) {
              expect(
                exchange.request.query,
                `missing ${p.name}`,
              ).toHaveProperty(p.name);
            }
            for (const [name, value] of Object.entries(
              exchange.request.query,
            )) {
              const p = params.find((x) => x.name === name);
              expect(p, `unknown query parameter ${name}`).toBeDefined();
              const v = validatorFor(
                p!.schema,
                `${op.operationId}:query:${name}`,
              );
              expect(v(value), `${name}: ${errors(v)}`).toBe(true);
            }
          }

          const schema = responseSchema(op, exchange.status);
          const v = validatorFor(
            schema,
            `${op.operationId}:response:${exchange.status}`,
          );
          expect(v(exchange.response.body), errors(v)).toBe(true);
        });
      }
    });
  }

  it("pull rows are in seq order and the bookmark is the last seq", () => {
    const pull = JSON.parse(readFileSync(resolve(dir, "pull.json"), "utf8"));
    for (const ex of pull.exchanges as Json[]) {
      const body = ex.response.body;
      if (ex.status !== 200 || body.changes.length === 0) continue;
      const seqs = body.changes.map((c: Json) => c.seq);
      expect([...seqs].sort((a, b) => a - b)).toEqual(seqs);
      expect(body.bookmark).toBe(seqs[seqs.length - 1]);
    }
  });

  it("the conflict fixture flags a conflict on the later push only", () => {
    const conflict = JSON.parse(
      readFileSync(resolve(dir, "conflict.json"), "utf8"),
    );
    const [first, second] = conflict.exchanges;
    expect(first.response.body.conflicts).toHaveLength(0);
    expect(second.response.body.conflicts).toHaveLength(1);
    const c = second.response.body.conflicts[0];
    expect(c.merged_version_id).toBe(first.request.body.rows[0].payload.id);
    expect(c.conflicting_version_id).toBe(
      second.request.body.rows[0].payload.id,
    );
  });
});
