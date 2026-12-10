import {
  buildEmail,
  buildPushPayload,
  deliverJob,
  type DeliveryDependencies,
  type NotificationJob,
  sendNotificationEmail,
} from "./index.ts";

import { FirebaseDeliveryError } from "../_shared/firebase.ts";

function equal(actual: unknown, expected: unknown) {
  if (actual !== expected) {
    throw new Error(
      `Expected ${JSON.stringify(expected)}, ` +
        `got ${JSON.stringify(actual)}`,
    );
  }
}

function fixture(
  overrides: Partial<NotificationJob> = {},
): NotificationJob {
  return {
    id: crypto.randomUUID(),
    notification_id: crypto.randomUUID(),
    recipient_user_id: crypto.randomUUID(),
    event_type: "list_updated",
    list_id: crypto.randomUUID(),
    list_name: "Shopping",
    actor_display_name: "Test sender",
    claim_token: crypto.randomUUID(),
    attempt_count: 1,
    delivery_channel: null,
    delivery_email: null,
    ...overrides,
  };
}

function dependencies(
  overrides: Partial<DeliveryDependencies> = {},
) {
  const calls = {
    devices: 0,
    push: 0,
    prepareEmail: 0,
    email: 0,
  };

  const deps: DeliveryDependencies = {
    validate: async () => true,

    devices: async () => {
      calls.devices++;
      return ["device-one"];
    },

    push: async () => {
      calls.push++;
    },

    prepareEmail: async () => {
      calls.prepareEmail++;
      return "recipient@example.invalid";
    },

    email: async () => {
      calls.email++;
    },

    ...overrides,
  };

  return { deps, calls };
}

Deno.test("Successful push does not invoke email fallback", async () => {
  const { deps, calls } = dependencies();

  const result = await deliverJob(fixture(), deps);

  equal(result.outcome, "sent");
  equal(result.channel, "push");
  equal(calls.push, 1);
  equal(calls.email, 0);
  equal(calls.prepareEmail, 0);
});

Deno.test("No registered devices invokes email fallback", async () => {
  const { deps, calls } = dependencies({
    devices: async () => [],
  });

  const result = await deliverJob(fixture(), deps);

  equal(result.outcome, "sent");
  equal(result.channel, "email");
  equal(calls.push, 0);
  equal(calls.email, 1);
  equal(calls.prepareEmail, 1);
});

Deno.test("All unregistered devices invoke email fallback", async () => {
  const { deps, calls } = dependencies({
    devices: async () => ["one", "two"],
    push: async () => {
      throw new FirebaseDeliveryError(404, true);
    },
  });

  const result = await deliverJob(fixture(), deps);

  equal(result.channel, "email");
  equal(result.outcome, "sent");
  equal(calls.email, 1);
});

Deno.test("Temporary push failures never trigger email", async () => {
  const { deps, calls } = dependencies({
    devices: async () => ["one", "two"],
    push: async (fid) => {
      if (fid === "one") {
        throw new FirebaseDeliveryError(404, true);
      }

      throw new FirebaseDeliveryError(503, false);
    },
  });

  const result = await deliverJob(fixture(), deps);

  equal(result.outcome, "retry");
  equal(calls.email, 0);
  equal(calls.prepareEmail, 0);
});

Deno.test("Partial push success completes delivery", async () => {
  const { deps, calls } = dependencies({
    devices: async () => ["one", "two"],
    push: async (fid) => {
      if (fid === "one") {
        throw new FirebaseDeliveryError(503, false);
      }
    },
  });

  const result = await deliverJob(fixture(), deps);

  equal(result.outcome, "sent");
  equal(result.channel, "push");
  equal(calls.email, 0);
});

Deno.test("Bound email retries bypass Firebase entirely", async () => {
  const { deps, calls } = dependencies();

  const result = await deliverJob(
    fixture({
      delivery_channel: "email",
      delivery_email: "recipient@example.invalid",
      attempt_count: 2,
    }),
    deps,
  );

  equal(result.outcome, "sent");
  equal(result.channel, "email");
  equal(calls.devices, 0);
  equal(calls.push, 0);
  equal(calls.email, 1);
});

Deno.test("Earlier uncertain push attempts prevent channel switching", async () => {
  const { deps, calls } = dependencies({
    devices: async () => [],
  });

  const result = await deliverJob(
    fixture({ attempt_count: 2 }),
    deps,
  );

  equal(result.outcome, "retry");
  equal(calls.email, 0);
});

Deno.test("Revoked access prevents provider contact", async () => {
  const { deps, calls } = dependencies({
    validate: async () => false,
  });

  const result = await deliverJob(fixture(), deps);

  equal(result.outcome, "cancelled");
  equal(calls.devices, 0);
  equal(calls.push, 0);
  equal(calls.email, 0);
});

Deno.test("Revocation during push processing prevents delivery", async () => {
  let validations = 0;

  const { deps, calls } = dependencies({
    validate: async () => ++validations === 1,
  });

  const result = await deliverJob(fixture(), deps);

  equal(result.outcome, "cancelled");
  equal(calls.push, 0);
  equal(calls.email, 0);
});

Deno.test("Email binding failure cancels delivery", async () => {
  const { deps, calls } = dependencies({
    devices: async () => [],
    prepareEmail: async () => null,
  });

  const result = await deliverJob(fixture(), deps);

  equal(result.outcome, "cancelled");
  equal(calls.email, 0);
});

Deno.test("Email provider failures remain retryable", async () => {
  const { deps } = dependencies({
    devices: async () => [],
    email: async () => {
      throw new Error("Temporary email failure");
    },
  });

  const result = await deliverJob(fixture(), deps);

  equal(result.outcome, "retry");
});

Deno.test("Existing invitation outcomes retain push-only delivery", async () => {
  for (
    const eventType of [
      "invitation_accepted",
      "invitation_declined",
    ]
  ) {
    const { deps, calls } = dependencies({
      devices: async () => [],
    });

    const result = await deliverJob(
      fixture({ event_type: eventType }),
      deps,
    );

    equal(result.outcome, "retry");
    equal(calls.email, 0);
    equal(calls.prepareEmail, 0);
  }
});

Deno.test("Push payload preserves established notification fields", () => {
  const job = fixture();
  const payload = buildPushPayload(job);

  equal(payload.event_type, job.event_type);
  equal(payload.notification_id, job.notification_id);
  equal(payload.recipient_user_id, job.recipient_user_id);
  equal(payload.list_id, job.list_id);
  equal(payload.list_name, job.list_name);
  equal(payload.actor_display_name, job.actor_display_name);
});

Deno.test("Notification email escapes user-controlled content", () => {
  const job = fixture({
    list_name: '<script>alert("test")</script>',
    actor_display_name: "A & B",
  });

  const email = buildEmail(
    job,
    "recipient@example.invalid",
  );

  equal(email.html.includes("<script>"), false);
  equal(email.html.includes("&lt;script&gt;"), true);
  equal(email.html.includes("A &amp; B"), true);

  equal(
    email.text.includes(
      `https://app.golistgo.net/list?id=${job.list_id}`,
    ),
    true,
  );
});

Deno.test("Email retries preserve idempotency identity and payload", async () => {
  const job = fixture();
  const address = "recipient@example.invalid";

  const submissions: string[] = [];

  const request: typeof fetch = async (input, init) => {
    const outgoing = new Request(input, init);

    equal(
      outgoing.headers.get("Idempotency-Key"),
      `list-notification/${job.id}`,
    );

    submissions.push(await outgoing.text());

    return Response.json({
      id: "test-provider-message",
    });
  };

  await sendNotificationEmail(
    job,
    address,
    "test-key",
    request,
  );

  await sendNotificationEmail(
    job,
    address,
    "test-key",
    request,
  );

  equal(submissions.length, 2);
  equal(submissions[0], submissions[1]);
});
