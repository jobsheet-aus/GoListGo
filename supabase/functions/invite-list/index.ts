import { createClient } from "npm:@supabase/supabase-js@2";
import { EMAIL_IDENTITY } from "../_shared/emailIdentity.ts";

import {
    type FirebaseServiceAccount,
    decodeBase64Json,
    createGoogleAccessToken,
    sendFirebaseDataMessage,
} from "../_shared/firebase.ts";

type PushDevice = {
    user_id: string;
    firebase_installation_id: string;
};

async function sendInvitationPush(
    serviceAccount: FirebaseServiceAccount,
    accessToken: string,
    target: PushDevice,
    invitationId: string,
    listId: string,
    listName: string,
    actorDisplayName: string,
): Promise<boolean> {
    try {
        await sendFirebaseDataMessage(
            serviceAccount,
            accessToken,
            target.firebase_installation_id,
            {
                event_type: "list_invitation",
                recipient_user_id: target.user_id,
                invitation_id: invitationId,
                list_id: listId,
                list_name: listName,
                actor_display_name: actorDisplayName,
            },
        );

        return true;
    } catch (error) {
        console.error(
            "GoListGo invitation push failed",
            error instanceof Error ? error.message : "Unknown error",
        );

        return false;
    }
}

function escapeHtml(
    value: string
): string {
    return value
        .replaceAll("&", "&amp;")
        .replaceAll("<", "&lt;")
        .replaceAll(">", "&gt;")
        .replaceAll('"', "&quot;")
        .replaceAll("'", "&#39;");
}

type PreparedInvitation = {
    invitation_id: string;
    list_id: string;
    list_name: string;
    recipient_email: string;
    sender_email: string;
    sender_display_name: string;
    expires_at: string;
    attempted_at: string;
};

import { browserCors } from "../_shared/browserCors.ts";

const UUID_PATTERN =
    /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;

function invitationError(message: string) {
    const normalised = message.toLowerCase();

    if (normalised.includes("already a member")) {
        return {
            status: 409,
            code: "ALREADY_MEMBER",
            error: "This user is already a member of the list",
        };
    }

    if (normalised.includes("invitation is already pending")) {
        return {
            status: 409,
            code: "INVITATION_PENDING",
            error: "An invitation is already pending for this email address",
        };
    }

    switch (message) {
        case "Daily invitation limit reached":
        case "Recipient invitation limit reached":
        case "Please wait before inviting this recipient again":
            return {
                status: 429,
                code: "RATE_LIMITED",
                error: message,
            };

        case "Invitation cannot be sent":
            return {
                status: 403,
                code: "INVITATION_UNAVAILABLE",
                error: message,
            };

        case "Verified email address required":
        case "List not found or access denied":
            return {
                status: 403,
                code: "ACCESS_DENIED",
                error: message,
            };

        case "Invitation not found or no longer active":
            return {
                status: 409,
                code: "INVITATION_INACTIVE",
                error: message,
            };

        case "Cannot invite your own account":
        case "Valid email address required":
        case "Sender and list are required":
            return {
                status: 400,
                code: "INVALID_REQUEST",
                error: message,
            };

        default:
            return {
                status: 500,
                code: "INVITATION_FAILED",
                error: "Could not prepare invitation",
            };
    }
}

async function sendInvitationEmail(
    resendApiKey: string,
    invitation: PreparedInvitation,
): Promise<void> {
    const url =
        "https://app.golistgo.net/invite?id=" +
        encodeURIComponent(invitation.invitation_id);

    const expiry = new Intl.DateTimeFormat("en-AU", {
        dateStyle: "long",
        timeZone: "UTC",
    }).format(new Date(invitation.expires_at));

    const sender = escapeHtml(invitation.sender_display_name);
    const senderEmail = escapeHtml(invitation.sender_email);
    const recipientEmail = escapeHtml(invitation.recipient_email);
    const listName = escapeHtml(invitation.list_name);
    const safeUrl = escapeHtml(url);

    const response = await fetch(
        "https://api.resend.com/emails",
        {
            method: "POST",
            headers: {
                Authorization: `Bearer ${resendApiKey}`,
                "Content-Type": "application/json",
                "Idempotency-Key":
                    `${invitation.invitation_id}:${invitation.attempted_at}`,
            },
            body: JSON.stringify({
                ...EMAIL_IDENTITY,
                to: [invitation.recipient_email],
                subject: "You've been invited to share a list on GoListGo",

                text: [
                    "GoListGo",
                    `${invitation.sender_display_name} (${invitation.sender_email}) has invited you to share a list.`,
                    invitation.list_name,
                    "View and update this list together from your computer, tablet or phone.",
                    `View invitation: ${url}`,
                    `Sign in using ${invitation.recipient_email} to accept the invitation.`,
                    `Expires ${expiry}`,
                    "If you were not expecting this invitation, you can safely ignore this email.",
                    "https://golistgo.net",
                ].join("\n\n"),

                html: `
                    <div style="font-family:Arial,sans-serif;font-size:15px;line-height:1.6;color:#20303d;max-width:560px;margin:0 auto;padding:24px">
                        <h2 style="font-size:24px;margin:0 0 24px;color:#087ea4">GoListGo</h2>

                        <h1 style="font-size:22px;margin:0 0 12px">You've been invited</h1>

                        <p>
                            <strong>${sender}</strong>
                            (${senderEmail}) has invited you to share a list.
                        </p>

                        <div style="background:#f5f7f9;border:1px solid #dce4ea;border-radius:8px;padding:18px;margin:20px 0">
                            <h2 style="font-size:20px;margin:0 0 4px">${listName}</h2>
                            <div style="font-size:13px;color:#64748b">Shared list invitation</div>
                        </div>

                        <p>
                            View and update this list together from your
                            computer, tablet or phone.
                        </p>

                        <p style="margin:24px 0">
                            <a href="${safeUrl}" style="display:inline-block;background:#087ea4;color:#ffffff;text-decoration:none;padding:12px 22px;border-radius:6px;font-weight:bold">
                                View invitation
                            </a>
                        </p>

                        <p>
                            Sign in using <strong>${recipientEmail}</strong>
                            to accept the invitation.
                        </p>

                        <p style="color:#64748b;font-size:13px">
                            Expires ${expiry}
                        </p>

                        <div style="border-top:1px solid #dce4ea;margin-top:24px;padding-top:16px;font-size:13px;color:#64748b">
                            <p>If you were not expecting this invitation, you can safely ignore this email.</p>
                            <a href="https://golistgo.net" style="color:#087ea4">golistgo.net</a>
                        </div>
                    </div>
                `,
            }),
            signal: AbortSignal.timeout(15000),
        },
    );

    if (!response.ok) {
        throw new Error(
            `Invitation email request failed: HTTP ${response.status}`,
        );
    }
}

export async function handleRequest(req: Request): Promise<Response> {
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

    const supabaseUrl = Deno.env.get("SUPABASE_URL");
    const publishableKeysJson =
        Deno.env.get("SUPABASE_PUBLISHABLE_KEYS");
    const serviceRoleKey =
        Deno.env.get("SUPABASE_SERVICE_ROLE_KEY");
    const resendApiKey = Deno.env.get("RESEND_API_KEY");
    const firebaseServiceAccountB64 =
        Deno.env.get("FIREBASE_SERVICE_ACCOUNT_B64");

    if (
        !supabaseUrl ||
        !publishableKeysJson ||
        !serviceRoleKey ||
        !resendApiKey
    ) {
        return respond({ error: "Server configuration error" }, 500);
    }

    const authorization = req.headers.get("Authorization");

    if (!authorization) {
        return respond({ error: "Authentication required" }, 401);
    }

    try {
        const publishableKey =
            JSON.parse(publishableKeysJson).default;

        if (!publishableKey) {
            return respond({ error: "Server configuration error" }, 500);
        }

        const userClient = createClient(
            supabaseUrl,
            publishableKey,
            {
                global: {
                    headers: { Authorization: authorization },
                },
                auth: {
                    persistSession: false,
                    autoRefreshToken: false,
                },
            },
        );

        const {
            data: { user },
            error: userError,
        } = await userClient.auth.getUser();

        if (userError || !user) {
            return respond({ error: "Authentication required" }, 401);
        }

        const body = await req.json().catch(() => null);

        if (!body || typeof body !== "object") {
            return respond({ error: "Invalid request" }, 400);
        }

        const listId =
            typeof body.listId === "string"
                ? body.listId.trim()
                : "";

        const email =
            typeof body.email === "string"
                ? body.email.trim().toLowerCase()
                : "";

        const resendId = body.resendInvitationId ?? null;

        if (
            !UUID_PATTERN.test(listId) ||
            !email ||
            (
                resendId !== null &&
                (
                    typeof resendId !== "string" ||
                    !UUID_PATTERN.test(resendId)
                )
            )
        ) {
            return respond({
                error: "Valid list and recipient details required",
            }, 400);
        }

        const adminClient = createClient(
            supabaseUrl,
            serviceRoleKey,
            {
                auth: {
                    persistSession: false,
                    autoRefreshToken: false,
                },
            },
        );

        const {
            data,
            error: preparationError,
        } = await adminClient
            .schema("jsimplelist")
            .rpc("prepare_list_invitation", {
                p_sender_id: user.id,
                p_list_id: listId,
                p_email: email,
                p_resend_invitation_id: resendId,
            });

        if (preparationError || !data) {
            const result = invitationError(
                preparationError?.message ?? "",
            );

            if (result.status === 500) {
                console.error(
                    "Invitation preparation failed",
                    preparationError?.code,
                );
            }

            return respond({
                error: result.error,
                code: result.code,
            }, result.status);
        }

        const invitation = data as PreparedInvitation;

        let emailAccepted = false;
        let emailStatusRecorded = false;

        try {
            await sendInvitationEmail(
                resendApiKey,
                invitation,
            );

            emailAccepted = true;

            const {
                data: recorded,
                error: recordError,
            } = await adminClient
                .schema("jsimplelist")
                .rpc("record_invitation_email_sent", {
                    p_invitation_id: invitation.invitation_id,
                    p_attempted_at: invitation.attempted_at,
                });

            emailStatusRecorded =
                !recordError && recorded === true;

            if (!emailStatusRecorded) {
                console.error(
                    "Could not record invitation email outcome",
                    recordError?.code,
                );
            }
        } catch (error) {
            console.error(
                "Invitation email processing failed",
                error instanceof Error ? error.name : "Unknown error",
            );
        }

        // Push is supplementary and cannot invalidate an invitation.
        let pushTargets = 0;
        let pushSent = 0;

        if (firebaseServiceAccountB64) {
            try {
                const {
                    data: devices,
                    error: deviceError,
                } = await adminClient
                    .schema("jsimplelist")
                    .from("push_devices")
                    .select("user_id,firebase_installation_id")
                    .eq("user_email", invitation.recipient_email);

                if (deviceError) {
                    throw deviceError;
                }

                // Verify that registered devices still belong to the
                // current invited account before disclosing list details.
                const candidates = (devices ?? []) as PushDevice[];

                const eligibleUsers = new Set<string>();

                for (const userId of new Set(
                    candidates.map(device => device.user_id),
                )) {
                    const {
                        data: account,
                        error: accountError,
                    } = await adminClient.auth.admin.getUserById(userId);

                    if (
                        !accountError &&
                        account.user?.email_confirmed_at &&
                        account.user.email?.trim().toLowerCase() ===
                            invitation.recipient_email
                    ) {
                        eligibleUsers.add(userId);
                    }
                }

                const targets = candidates.filter(
                    device => eligibleUsers.has(device.user_id),
                );

                pushTargets = targets.length;

                if (targets.length > 0) {
                    const serviceAccount =
                        decodeBase64Json(firebaseServiceAccountB64);

                    const accessToken =
                        await createGoogleAccessToken(serviceAccount);

                    for (const target of targets) {
                        const sent = await sendInvitationPush(
                            serviceAccount,
                            accessToken,
                            target,
                            invitation.invitation_id,
                            invitation.list_id,
                            invitation.list_name,
                            invitation.sender_display_name,
                        );

                        if (sent) {
                            pushSent += 1;
                        }
                    }
                }
            } catch {
                console.error("Invitation push processing failed");
            }
        }

        // A delivery failure does not roll back the invitation.
        return respond({
            invitationId: invitation.invitation_id,
            email: invitation.recipient_email,
            listId: invitation.list_id,
            expiresAt: invitation.expires_at,
            emailAccepted,
            emailStatusRecorded,
            pushTargets,
            pushSent,
        });
    } catch {
        console.error("Unexpected invitation processing failure");

        return respond({
            error: "Could not process invitation",
            code: "INVITATION_FAILED",
        }, 500);
    }
}

if (import.meta.main) {
    Deno.serve(handleRequest);
}
