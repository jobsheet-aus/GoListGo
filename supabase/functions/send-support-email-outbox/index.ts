import { createClient } from "npm:@supabase/supabase-js@2";
import { EMAIL_IDENTITY } from "../_shared/emailIdentity.ts";


export type SupportEmailJob = {
    job_id: string;
    delivery_token: string;
    recipient_email: string;
    from_support: boolean;
};

const APP_URL = "https://app.golistgo.net/";


export async function authorised(
    supplied: string | null,
    expected: string,
): Promise<boolean> {
    if (!supplied || !expected) return false;

    const encoder = new TextEncoder();

    const key = await crypto.subtle.importKey(
        "raw",
        encoder.encode(expected),
        { name: "HMAC", hash: "SHA-256" },
        false,
        ["sign", "verify"],
    );

    const signature = await crypto.subtle.sign(
        "HMAC",
        key,
        encoder.encode(expected),
    );

    return await crypto.subtle.verify(
        "HMAC",
        key,
        signature,
        encoder.encode(supplied),
    );
}

export function buildEmail(job: SupportEmailJob) {
    const subject = job.from_support
        ? "You have a new GoListGo support reply"
        : "New GoListGo support message";

    const introduction = job.from_support
        ? "A reply is available in your GoListGo support correspondence."
        : "A new message is available in the GoListGo support inbox.";

    const instruction = job.from_support
        ? "Sign in and select Support from the Account menu."
        : "Sign in, select Support from the Account menu and open Support administration.";

    const footer =
        "This is an automated notification. Please do not reply to this email.";

    return {
        ...EMAIL_IDENTITY,
        to: [job.recipient_email],
        subject,
        text: [
            introduction,
            "",
            instruction,
            "",
            APP_URL,
            "",
            footer,
        ].join("\n"),
        html: `
            <div style="font-family:Arial,sans-serif;color:#243746;max-width:560px;margin:auto;padding:24px">
                <h1 style="color:#087ea4;font-size:26px;margin:0 0 24px">
                    GoListGo
                </h1>
                <h2 style="font-size:18px;margin:0 0 16px">
                    ${subject}
                </h2>
                <p>${introduction}</p>
                <p style="margin:24px 0">
                    <a href="${APP_URL}"
                       style="display:inline-block;background:#087ea4;color:#fff;padding:12px 20px;text-decoration:none;border-radius:5px">
                        Open GoListGo
                    </a>
                </p>
                <p>${instruction}</p>
                <hr style="border:0;border-top:1px solid #e2e8f0;margin:24px 0">
                <p style="font-size:12px;color:#64748b">
                    ${footer}
                </p>
            </div>
        `,
    };
}

export async function sendEmail(
    job: SupportEmailJob,
    apiKey: string,
    request: typeof fetch = fetch,
): Promise<void> {
    const response = await request(
        "https://api.resend.com/emails",
        {
            method: "POST",
            headers: {
                "Authorization": `Bearer ${apiKey}`,
                "Content-Type": "application/json",
                "Idempotency-Key": `support-email/${job.job_id}`,
            },
            body: JSON.stringify(buildEmail(job)),
            signal: AbortSignal.timeout(10000),
        },
    );

    if (!response.ok) {
        throw new Error(
            `Email provider returned HTTP ${response.status}`,
        );
    }

    const result = await response.json();

    if (
        typeof result?.id !== "string" ||
        !result.id
    ) {
        throw new Error("Email acceptance could not be confirmed");
    }
}

export async function processJobs(
    jobs: SupportEmailJob[],
    send: (job: SupportEmailJob) => Promise<void>,
    finish: (
        job: SupportEmailJob,
        sent: boolean,
    ) => Promise<boolean>,
) {
    let sent = 0;
    let failed = 0;
    let unconfirmed = 0;

    for (const job of jobs) {
        let delivered = false;

        try {
            await send(job);
            delivered = true;
        } catch {
            console.error(
                "Support email submission failed",
                job.job_id,
            );
        }

        try {
            const recorded = await finish(job, delivered);

            if (!recorded) {
                throw new Error("Delivery claim no longer available");
            }

            if (delivered) {
                sent += 1;
            } else {
                failed += 1;
            }
        } catch {
            unconfirmed += 1;

            console.error(
                "Support email outcome could not be recorded",
                job.job_id,
            );
        }
    }

    return {
        processed: jobs.length,
        sent,
        failed,
        unconfirmed,
    };
}

export async function handleRequest(
    req: Request,
): Promise<Response> {
    const headers = {
        "Cache-Control": "no-store",
    };

    function respond(
        body: Record<string, unknown>,
        status: number,
    ) {
        return Response.json(body, {
            status,
            headers,
        });
    }

    if (req.method !== "POST") {
        return respond(
            { error: "Method not allowed" },
            405,
        );
    }

    const workerSecret =
        Deno.env.get("SUPPORT_EMAIL_WORKER_SECRET");

    if (!workerSecret) {
        return respond(
            { error: "Server configuration error" },
            500,
        );
    }

    if (!await authorised(
        req.headers.get("X-Worker-Secret"),
        workerSecret,
    )) {
        return respond(
            { error: "Authentication required" },
            401,
        );
    }

    const supabaseUrl =
        Deno.env.get("SUPABASE_URL");

    const serviceRoleKey =
        Deno.env.get("SUPABASE_SERVICE_ROLE_KEY");

    const resendApiKey =
        Deno.env.get("RESEND_API_KEY");

    if (
        !supabaseUrl ||
        !serviceRoleKey ||
        !resendApiKey
    ) {
        return respond(
            { error: "Server configuration error" },
            500,
        );
    }

    try {
        const admin = createClient(
            supabaseUrl,
            serviceRoleKey,
            {
                auth: {
                    persistSession: false,
                    autoRefreshToken: false,
                },
            },
        ).schema("jsimplelist");

        const { data, error } =
            await admin.rpc("claim_support_email_jobs");

        if (error || !Array.isArray(data)) {
            throw new Error("Could not claim support email jobs");
        }

        const result = await processJobs(
            data as SupportEmailJob[],
            job => sendEmail(job, resendApiKey),
            async (job, sent) => {
                const { data, error } = await admin.rpc(
                    "finish_support_email_job",
                    {
                        p_job_id: job.job_id,
                        p_delivery_token: job.delivery_token,
                        p_sent: sent,
                    },
                );

                if (error) throw error;

                return data === true;
            },
        );

        if (result.processed > 0) {
            console.log(
                "GoListGo support email outbox processed",
                result,
            );
        }

        return respond(
            result,
            result.unconfirmed > 0 ? 503 : 200,
        );
    } catch {
        console.error("Support email worker failed");

        return respond(
            { error: "Could not process support email outbox" },
            500,
        );
    }
}

if (import.meta.main) {
    Deno.serve(handleRequest);
}