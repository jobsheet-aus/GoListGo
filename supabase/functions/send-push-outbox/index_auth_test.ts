import { assertEquals } from "jsr:@std/assert";

import { deliverJob, handleRequest, type NotificationJob } from "./index.ts";

const environmentValues: Record<string, string> = {
  SUPABASE_URL: "https://test.example.com",
  SUPABASE_SERVICE_ROLE_KEY: "test-service-role",
  SUPABASE_PUBLISHABLE_KEYS: JSON.stringify({
    default: "test-publishable-key",
  }),
  NOTIFICATION_WORKER_SECRET: "test-worker-secret",
};

function environment(name: string): string | undefined {
  return environmentValues[name];
}

function fixture() {
  const calls: string[] = [];

  const transport: typeof fetch = async (input, init) => {
    const url = new URL(
      input instanceof Request ? input.url : input.toString(),
    );

    const headers = new Headers(
      init?.headers ??
        (input instanceof Request ? input.headers : undefined),
    );

    calls.push(url.pathname);

    if (url.pathname === "/auth/v1/user") {
      if (
        headers.get("Authorization") ===
          "Bearer valid-user-token"
      ) {
        return Response.json({
          id: "12345678-1234-1234-1234-123456789abc",
          aud: "authenticated",
          role: "authenticated",
          app_metadata: {},
          user_metadata: {},
          created_at: "2026-01-01T00:00:00Z",
        });
      }

      return Response.json(
        { message: "Invalid token", code: "bad_jwt" },
        { status: 401 },
      );
    }

    if (
      url.pathname ===
        "/rest/v1/rpc/claim_notification_delivery"
    ) {
      return Response.json([]);
    }

    throw new Error("Unexpected HTTP request");
  };

  function invoke(
    headers: Record<string, string> = {},
    method = "POST",
  ) {
    return handleRequest(
      new Request(
        "https://test.example.com/functions/v1/send-push-outbox",
        { method, headers },
      ),
      environment,
      transport,
    );
  }

  return { calls, invoke };
}

const queuePath = "/rest/v1/rpc/claim_notification_delivery";

Deno.test("Unauthenticated requests cannot access the queue", async () => {
  const { calls, invoke } = fixture();

  const response = await invoke();

  assertEquals(response.status, 401);
  assertEquals(calls, []);
});

Deno.test("Incorrect worker secrets cannot access the queue", async () => {
  const { calls, invoke } = fixture();

  const response = await invoke({
    "X-Worker-Secret": "incorrect-secret",
  });

  assertEquals(response.status, 401);
  assertEquals(calls, []);
});

Deno.test("Correct worker secret authorises scheduled processing", async () => {
  const { calls, invoke } = fixture();

  const response = await invoke({
    "X-Worker-Secret": "test-worker-secret",
  });

  assertEquals(response.status, 200);
  assertEquals(calls, [queuePath]);

  assertEquals(await response.json(), {
    processed: 0,
    sent: 0,
    failed: 0,
    cancelled: 0,
    unconfirmed: 0,
  });
});

Deno.test("Malformed bearer credentials are rejected", async () => {
  const { calls, invoke } = fixture();

  for (
    const authorization of [
      "invalid",
      "Basic credentials",
      "Bearer",
      "Bearer token extra",
    ]
  ) {
    const response = await invoke({
      Authorization: authorization,
    });

    assertEquals(response.status, 401);
  }

  assertEquals(calls, []);
});

Deno.test("Invalid user tokens cannot access the queue", async () => {
  const { calls, invoke } = fixture();

  const response = await invoke({
    Authorization: "Bearer invalid-user-token",
  });

  assertEquals(response.status, 401);
  assertEquals(calls, ["/auth/v1/user"]);
});

Deno.test("Verified users may trigger processing without receiving queue statistics", async () => {
  const { calls, invoke } = fixture();

  const response = await invoke({
    Authorization: "Bearer valid-user-token",
  });

  assertEquals(response.status, 200);

  assertEquals(calls, [
    "/auth/v1/user",
    queuePath,
  ]);

  assertEquals(await response.json(), {
    accepted: true,
  });
});

Deno.test("An incorrect worker secret does not elevate a verified user", async () => {
  const { calls, invoke } = fixture();

  const response = await invoke({
    Authorization: "Bearer valid-user-token",
    "X-Worker-Secret": "incorrect-secret",
  });

  assertEquals(response.status, 200);

  assertEquals(calls, [
    "/auth/v1/user",
    queuePath,
  ]);

  assertEquals(await response.json(), {
    accepted: true,
  });
});

Deno.test("Unsupported methods do not access the queue", async () => {
  const { calls, invoke } = fixture();

  const response = await invoke({}, "GET");

  assertEquals(response.status, 405);
  assertEquals(calls, []);
});

Deno.test("Disallowed browser origins cannot access the queue", async () => {
  const { calls, invoke } = fixture();

  const response = await invoke({
    Origin: "https://untrusted.example.com",
    "X-Worker-Secret": "test-worker-secret",
  });

  assertEquals(response.status, 403);
  assertEquals(calls, []);
});

Deno.test("Browser preflight does not require credentials or access the queue", async () => {
  const { calls, invoke } = fixture();

  const response = await invoke({
    Origin: "https://app.golistgo.net",
  }, "OPTIONS");

  assertEquals(response.status, 204);
  assertEquals(calls, []);
});

Deno.test("Confirmed push acceptance survives subsequent validation failure", async () => {
  const job: NotificationJob = {
    id: "job",
    notification_id: "notification",
    recipient_user_id: "recipient",
    event_type: "list_updated",
    list_id: "list",
    list_name: "Shopping",
    actor_display_name: "Sender",
    claim_token: "claim",
    attempt_count: 1,
    delivery_channel: null,
    delivery_email: null,
  };

  let validations = 0;
  const delivered: string[] = [];

  const result = await deliverJob(job, {
    validate: async () => {
      validations += 1;

      if (validations > 2) {
        throw new Error("Validation temporarily unavailable");
      }

      return true;
    },

    devices: async () => ["first-device", "second-device"],

    push: async (fid) => {
      delivered.push(fid);
    },

    prepareEmail: async () => {
      throw new Error("Email fallback must not occur");
    },

    email: async () => {
      throw new Error("Email fallback must not occur");
    },
  });

  assertEquals(delivered, ["first-device"]);

  assertEquals(result, {
    outcome: "sent",
    channel: "push",
    error: null,
  });
});
