import { createClient } from "npm:@supabase/supabase-js@2";

import {
    type FirebaseServiceAccount,
    decodeBase64Json,
    createGoogleAccessToken,
    sendFirebaseDataMessage,
} from "../_shared/firebase.ts";

type PushOutboxRow = {
    id: string;
    notification_id: string;
    recipient_user_id: string;
    event_type: string;
    list_id: string | null;
    actor_user_id: string | null;
    list_name: string;
    actor_display_name: string;
    attempt_count: number;
};

type PushDevice = {
    firebase_installation_id: string;
};

async function sendPush(
    serviceAccount: FirebaseServiceAccount,
    accessToken: string,
    fid: string,
    row: PushOutboxRow,
): Promise<void> {
    await sendFirebaseDataMessage(
        serviceAccount,
        accessToken,
        fid,
        {
            event_type: row.event_type,
            recipient_user_id: row.recipient_user_id,
            notification_id: row.notification_id,
            list_id: row.list_id ?? "",
            list_name: row.list_name,
            actor_display_name: row.actor_display_name,
        },
    );
}

Deno.serve(async (req: Request) => {
    if (req.method !== "POST") {
        return Response.json(
            { error: "Method not allowed" },
            { status: 405 }
        );
    }

    const supabaseUrl =
        Deno.env.get("SUPABASE_URL");

    const publishableKeysJson =
        Deno.env.get(
            "SUPABASE_PUBLISHABLE_KEYS"
        );

    const serviceRoleKey =
        Deno.env.get(
            "SUPABASE_SERVICE_ROLE_KEY"
        );

    const firebaseServiceAccountB64 =
        Deno.env.get(
            "FIREBASE_SERVICE_ACCOUNT_B64"
        );

    const authorization =
        req.headers.get("Authorization");

    if (
        !supabaseUrl ||
        !publishableKeysJson ||
        !serviceRoleKey ||
        !firebaseServiceAccountB64
    ) {
        return Response.json(
            { error: "Server configuration error" },
            { status: 500 }
        );
    }

    if (!authorization) {
        return Response.json(
            { error: "Authentication required" },
            { status: 401 }
        );
    }

    try {
        /*
         * Require a genuine signed-in GoListGo user to nudge the worker.
         * The caller receives no outbox contents or FIDs.
         */
        const publishableKeys =
            JSON.parse(
                publishableKeysJson
            );

        const publishableKey =
            publishableKeys.default;

        if (!publishableKey) {
            throw new Error(
                "Publishable key unavailable"
            );
        }

        const userClient =
            createClient(
                supabaseUrl,
                publishableKey,
                {
                    global: {
                        headers: {
                            Authorization:
                                authorization,
                        },
                    },
                    auth: {
                        persistSession: false,
                        autoRefreshToken: false,
                    },
                }
            );

        const {
            data: { user },
            error: userError,
        } =
            await userClient.auth.getUser();

        if (userError || !user) {
            return Response.json(
                { error: "Authentication required" },
                { status: 401 }
            );
        }

        const adminClient =
            createClient(
                supabaseUrl,
                serviceRoleKey,
                {
                    auth: {
                        persistSession: false,
                        autoRefreshToken: false,
                    },
                }
            );

        const {
            data: pendingRows,
            error: pendingError,
        } =
            await adminClient
                .schema("jsimplelist")
                .from("push_outbox")
                .select(
                    "id,notification_id,recipient_user_id,event_type,list_id,actor_user_id,list_name,actor_display_name,attempt_count"
                )
                .is("sent_at", null)
                .lte(
                    "next_attempt_at",
                    new Date().toISOString()
                )
                .order(
                    "created_at",
                    { ascending: true }
                )
                .limit(20);

        if (pendingError) {
            throw pendingError;
        }

        const rows =
            (pendingRows ?? []) as PushOutboxRow[];

        if (rows.length === 0) {
            return Response.json(
                {
                    processed: 0,
                    sent: 0,
                    failed: 0,
                },
                { status: 200 }
            );
        }

        const serviceAccount =
            decodeBase64Json(
                firebaseServiceAccountB64
            );

        const accessToken =
            await createGoogleAccessToken(
                serviceAccount
            );

        let sent = 0;
        let failed = 0;

        for (const row of rows) {
            const attemptTime =
                new Date().toISOString();

            try {
                const {
                    data: devices,
                    error: deviceError,
                } =
                    await adminClient
                        .schema("jsimplelist")
                        .from("push_devices")
                        .select(
                            "firebase_installation_id"
                        )
                        .eq(
                            "user_id",
                            row.recipient_user_id
                        );

                if (deviceError) {
                    throw deviceError;
                }

                const targets =
                    (devices ?? []) as PushDevice[];

                if (targets.length === 0) {
                    throw new Error(
                        "Recipient has no registered push device"
                    );
                }

                let successfulTargets = 0;

                for (const target of targets) {
                    try {
                        await sendPush(
                            serviceAccount,
                            accessToken,
                            target.firebase_installation_id,
                            row
                        );

                        successfulTargets += 1;
                    } catch (targetError) {
                        console.error(
                            "GoListGo outbox target failed",
                            targetError
                        );
                    }
                }

                if (successfulTargets === 0) {
                    throw new Error(
                        "FCM failed for all registered devices"
                    );
                }

                const {
                    error: updateError,
                } =
                    await adminClient
                        .schema("jsimplelist")
                        .from("push_outbox")
                        .update({
                            attempt_count:
                                row.attempt_count + 1,

                            last_attempt_at:
                                attemptTime,

                            sent_at:
                                attemptTime,

                            last_error:
                                null,
                        })
                        .eq(
                            "id",
                            row.id
                        )
                        .is(
                            "sent_at",
                            null
                        );

                if (updateError) {
                    throw updateError;
                }

                sent += 1;
            } catch (error) {
                failed += 1;

                const message =
                    error instanceof Error
                        ? error.message
                        : String(error);

                console.error(
                    "GoListGo outbox delivery failed",
                    {
                        outboxId:
                            row.id,

                        error:
                            message,
                    }
                );

                const nextAttempt =
                    new Date(
                        Date.now() +
                        5 * 60 * 1000
                    ).toISOString();

                await adminClient
                    .schema("jsimplelist")
                    .from("push_outbox")
                    .update({
                        attempt_count:
                            row.attempt_count + 1,

                        last_attempt_at:
                            attemptTime,

                        next_attempt_at:
                            nextAttempt,

                        last_error:
                            message.slice(0, 2000),
                    })
                    .eq(
                        "id",
                        row.id
                    )
                    .is(
                        "sent_at",
                        null
                    );
            }
        }

        console.log(
            "GoListGo push outbox processed",
            {
                processed:
                    rows.length,

                sent,
                failed,
            }
        );

        return Response.json(
            {
                processed:
                    rows.length,

                sent,
                failed,
            },
            { status: 200 }
        );
    } catch (error) {
        console.error(
            "GoListGo push outbox worker failed",
            error
        );

        return Response.json(
            {
                error:
                    "Could not process push outbox",
            },
            { status: 500 }
        );
    }
});
