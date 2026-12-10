import { createClient } from "npm:@supabase/supabase-js@2";

import { browserCors } from "../_shared/browserCors.ts";
import { EMAIL_IDENTITY } from "../_shared/emailIdentity.ts";
import { authorised } from "../_shared/secretAuth.ts";

import {
  createGoogleAccessToken,
  decodeBase64Json,
  isUnregisteredFirebaseDevice,
  sendFirebaseDataMessage,
} from "../_shared/firebase.ts";

export type NotificationJob = {
  id: string;
  notification_id: string;
  recipient_user_id: string;
  event_type: string;
  list_id: string | null;
  list_name: string;
  actor_display_name: string;
  claim_token: string;
  attempt_count: number;
  delivery_channel: "push" | "email" | null;
  delivery_email: string | null;
};

export type DeliveryResult = {
  outcome: "sent" | "retry" | "cancelled";
  channel: "push" | "email" | null;
  error: string | null;
};

export type DeliveryDependencies = {
  validate: (job: NotificationJob) => Promise<boolean>;
  devices: (job: NotificationJob) => Promise<string[]>;
  push: (
    fid: string,
    payload: Record<string, string>,
  ) => Promise<void>;
  prepareEmail: (
    job: NotificationJob,
  ) => Promise<string | null>;
  email: (
    job: NotificationJob,
    address: string,
  ) => Promise<void>;
};

const APP_URL = "https://app.golistgo.net/";

function retry(error: string): DeliveryResult {
  return {
    outcome: "retry",
    channel: null,
    error,
  };
}

function cancelled(error: string): DeliveryResult {
  return {
    outcome: "cancelled",
    channel: null,
    error,
  };
}

function sent(channel: "push" | "email"): DeliveryResult {
  return {
    outcome: "sent",
    channel,
    error: null,
  };
}

export function buildPushPayload(
  job: NotificationJob,
): Record<string, string> {
  return {
    event_type: job.event_type,
    recipient_user_id: job.recipient_user_id,
    notification_id: job.notification_id,
    list_id: job.list_id ?? "",
    list_name: job.list_name,
    actor_display_name: job.actor_display_name,
  };
}

function escapeHtml(value: string): string {
  return value
    .replaceAll("&", "&amp;")
    .replaceAll("<", "&lt;")
    .replaceAll(">", "&gt;")
    .replaceAll('"', "&quot;")
    .replaceAll("'", "&#39;");
}

export function buildEmail(
  job: NotificationJob,
  address: string,
) {
  if (job.event_type !== "list_updated" || !job.list_id) {
    throw new Error("Invalid list notification email");
  }

  const url = new URL("list", APP_URL);
  url.searchParams.set("id", job.list_id);

  const link = url.toString();

  const message = `${job.actor_display_name} has notified you ` +
    `of changes to ${job.list_name}.`;

  const footer = "This is an automated notification. " +
    "Please do not reply to this email.";

  return {
    ...EMAIL_IDENTITY,
    to: [address],
    subject: "A shared GoListGo list has been updated",
    text: [
      message,
      "",
      "Open your shared list:",
      link,
      "",
      "Sign in to view the current list.",
      "",
      footer,
    ].join("\n"),
    html: `
            <div style="font-family:Arial,sans-serif;color:#243746;max-width:560px;margin:auto;padding:24px">
                <h1 style="color:#087ea4;font-size:26px">
                    GoListGo
                </h1>
                <p>${escapeHtml(message)}</p>
                <p style="margin:24px 0">
                    <a href="${escapeHtml(link)}"
                       style="display:inline-block;background:#087ea4;color:#fff;padding:12px 20px;text-decoration:none;border-radius:5px">
                        Open shared list
                    </a>
                </p>
                <p>Sign in to view the current list.</p>
                <hr style="border:0;border-top:1px solid #e2e8f0">
                <p style="font-size:12px;color:#64748b">
                    ${footer}
                </p>
            </div>
        `,
  };
}

export async function sendNotificationEmail(
  job: NotificationJob,
  address: string,
  apiKey: string,
  request: typeof fetch = fetch,
): Promise<void> {
  const response = await request(
    "https://api.resend.com/emails",
    {
      method: "POST",
      headers: {
        Authorization: `Bearer ${apiKey}`,
        "Content-Type": "application/json",
        "Idempotency-Key": `list-notification/${job.id}`,
      },
      body: JSON.stringify(buildEmail(job, address)),
      signal: AbortSignal.timeout(10000),
    },
  );

  if (!response.ok) {
    throw new Error(
      `Email provider returned HTTP ${response.status}`,
    );
  }

  const result = await response.json();

  if (typeof result?.id !== "string" || !result.id) {
    throw new Error("Email acceptance could not be confirmed");
  }
}

async function deliverEmail(
  job: NotificationJob,
  deps: DeliveryDependencies,
): Promise<DeliveryResult> {
  const address = await deps.prepareEmail(job);

  if (!address) {
    return cancelled(
      "Verified recipient email no longer available",
    );
  }

  if (!await deps.validate(job)) {
    return cancelled(
      "Notification access no longer available",
    );
  }

  await deps.email(job, address);

  return sent("email");
}

export async function deliverJob(
  job: NotificationJob,
  deps: DeliveryDependencies,
): Promise<DeliveryResult> {
  let accepted = false;

  try {
    if (!await deps.validate(job)) {
      return cancelled(
        "Notification access no longer available",
      );
    }

    // Once bound, email delivery remains authoritative.
    if (job.delivery_channel === "email") {
      return await deliverEmail(job, deps);
    }

    const devices = [
      ...new Set(await deps.devices(job)),
    ];

    const payload = buildPushPayload(job);

    let ambiguous = false;
    let accessLost = false;

    // Each device is independently evaluated.
    for (const fid of devices) {
      if (!await deps.validate(job)) {
        accessLost = true;
        break;
      }

      try {
        await deps.push(fid, payload);
        accepted = true;
      } catch (error) {
        if (!isUnregisteredFirebaseDevice(error)) {
          ambiguous = true;
        }
      }
    }

    // One successful device submission completes the job.
    if (accepted) {
      return sent("push");
    }

    if (accessLost) {
      return cancelled(
        "Notification access no longer available",
      );
    }

    if (ambiguous) {
      return retry("Push delivery could not be confirmed");
    }

    // Existing invitation notifications remain push-only.
    if (job.event_type !== "list_updated") {
      return retry("No usable push devices");
    }

    // An earlier worker might have submitted a push before
    // losing its connection or terminating. Do not switch
    // channels automatically after an uncertain earlier attempt.
    if (job.attempt_count > 1) {
      return retry("Earlier push delivery remains unresolved");
    }

    // No devices, or every device was definitively unregistered.
    return await deliverEmail(job, deps);
  } catch {
    if (accepted) {
      return sent("push");
    }

    return retry("Notification delivery could not be completed");
  }
}

export async function handleRequest(
  req: Request,
  environment: (name: string) => string | undefined = (name) =>
    Deno.env.get(name),
  request: typeof fetch = fetch,
): Promise<Response> {
  const { headers, allowed } = browserCors(req);

  function respond(body: object, status = 200) {
    return Response.json(body, { status, headers });
  }

  if (!allowed) {
    return respond({ error: "Origin not allowed" }, 403);
  }

  if (req.method === "OPTIONS") {
    return new Response(null, { status: 204, headers });
  }

  if (req.method !== "POST") {
    return respond({ error: "Method not allowed" }, 405);
  }

  const supabaseUrl = environment("SUPABASE_URL");
  const serviceRoleKey = environment("SUPABASE_SERVICE_ROLE_KEY");

  if (!supabaseUrl || !serviceRoleKey) {
    return respond(
      { error: "Server configuration error" },
      500,
    );
  }

  const authOptions = {
    persistSession: false,
    autoRefreshToken: false,
  };

  try {
    // Scheduled worker requests use a dedicated server secret.
    // Existing Android and browser callers use a verified session.
    const workerSecret = environment("NOTIFICATION_WORKER_SECRET");

    const workerAuthorised = Boolean(
      workerSecret &&
        await authorised(
          req.headers.get("X-Worker-Secret"),
          workerSecret,
        ),
    );

    if (!workerAuthorised) {
      const authorization = req.headers.get("Authorization");

      const bearer = authorization?.match(/^Bearer ([^\s]+)$/i);

      if (!bearer) {
        return respond(
          { error: "Authentication required" },
          401,
        );
      }

      const publishableKeys = environment("SUPABASE_PUBLISHABLE_KEYS");

      const publishableKey = publishableKeys
        ? JSON.parse(publishableKeys).default
        : null;

      if (!publishableKey) {
        return respond(
          { error: "Server configuration error" },
          500,
        );
      }

      const userClient = createClient(
        supabaseUrl,
        publishableKey,
        {
          auth: authOptions,
          global: {
            fetch: request,
          },
        },
      );

      const {
        data: { user },
        error,
      } = await userClient.auth.getUser(bearer[1]);

      if (error || !user) {
        return respond(
          { error: "Authentication required" },
          401,
        );
      }
    }

    const admin = createClient(
      supabaseUrl,
      serviceRoleKey,
      {
        auth: authOptions,
        global: { fetch: request },
      },
    ).schema("jsimplelist");

    // Firebase credentials are resolved only when needed.
    // Email-only recipients do not depend on Firebase OAuth.
    let firebaseAccount: ReturnType<typeof decodeBase64Json> | undefined;

    let firebaseToken: string | undefined;

    const deps: DeliveryDependencies = {
      validate: async (job) => {
        const { data, error } = await admin.rpc(
          "validate_notification_delivery",
          {
            p_job_id: job.id,
            p_delivery_token: job.claim_token,
          },
        );

        if (error) throw error;

        return data === true;
      },

      devices: async (job) => {
        const { data, error } = await admin
          .from("push_devices")
          .select("firebase_installation_id")
          .eq("user_id", job.recipient_user_id);

        if (error) throw error;

        return (data ?? []).map(
          (device) => device.firebase_installation_id,
        );
      },

      push: async (fid, payload) => {
        if (!firebaseAccount) {
          const encoded = environment(
            "FIREBASE_SERVICE_ACCOUNT_B64",
          );

          if (!encoded) {
            throw new Error(
              "Firebase configuration unavailable",
            );
          }

          firebaseAccount = decodeBase64Json(encoded);
        }

        if (!firebaseToken) {
          firebaseToken = await createGoogleAccessToken(
            firebaseAccount,
          );
        }

        await sendFirebaseDataMessage(
          firebaseAccount,
          firebaseToken,
          fid,
          payload,
        );
      },

      prepareEmail: async (job) => {
        const { data, error } = await admin.rpc(
          "prepare_notification_email",
          {
            p_job_id: job.id,
            p_delivery_token: job.claim_token,
          },
        );

        if (error) throw error;

        return typeof data === "string" ? data : null;
      },

      email: async (job, address) => {
        const apiKey = environment("RESEND_API_KEY");

        if (!apiKey) {
          throw new Error(
            "Email configuration unavailable",
          );
        }

        await sendNotificationEmail(
          job,
          address,
          apiKey,
        );
      },
    };

    let processed = 0;
    let sentCount = 0;
    let failed = 0;
    let cancelledCount = 0;
    let unconfirmed = 0;

    // Bound the work started during a single invocation.
    const deadline = Date.now() + 20000;

    while (processed < 20 && Date.now() < deadline) {
      const { data, error } = await admin.rpc(
        "claim_notification_delivery",
      );

      if (error || !Array.isArray(data)) {
        throw new Error(
          "Could not claim notification delivery",
        );
      }

      if (data.length === 0) break;

      const job = data[0] as NotificationJob;

      processed += 1;

      const result = await deliverJob(job, deps);

      try {
        const { data: recorded, error: finishError } = await admin.rpc(
          "finish_notification_delivery",
          {
            p_job_id: job.id,
            p_delivery_token: job.claim_token,
            p_outcome: result.outcome,
            p_channel: result.channel,
            p_error: result.error,
          },
        );

        if (finishError || recorded !== true) {
          throw new Error(
            "Delivery claim no longer available",
          );
        }

        switch (result.outcome) {
          case "sent":
            sentCount += 1;
            break;

          case "retry":
            failed += 1;
            break;

          case "cancelled":
            cancelledCount += 1;
            break;
        }
      } catch {
        unconfirmed += 1;

        console.error(
          "Notification outcome could not be recorded",
          job.id,
        );
      }
    }

    // Do not expose other users' delivery activity to clients.
    if (!workerAuthorised) {
      return respond({ accepted: true });
    }

    const result = {
      processed,
      sent: sentCount,
      failed,
      cancelled: cancelledCount,
      unconfirmed,
    };

    if (processed > 0) {
      console.log(
        "GoListGo notification outbox processed",
        result,
      );
    }

    return respond(
      result,
      unconfirmed > 0 ? 503 : 200,
    );
  } catch {
    console.error("Notification outbox worker failed");

    return respond(
      { error: "Could not process notification outbox" },
      500,
    );
  }
}

if (import.meta.main) {
  Deno.serve((req) => handleRequest(req));
}
