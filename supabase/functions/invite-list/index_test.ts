import { handleRequest } from "./index.ts";

function assert(
    condition: unknown,
    message: string,
): asserts condition {
    if (!condition) {
        throw new Error(message);
    }
}

function equal(actual: unknown, expected: unknown) {
    assert(
        actual === expected,
        `Expected ${JSON.stringify(expected)}, got ${JSON.stringify(actual)}`,
    );
}

const senderId = crypto.randomUUID();
const listId = crypto.randomUUID();
const invitationId = crypto.randomUUID();

const senderEmail = "sender@example.invalid";
const recipientEmail = "recipient@example.invalid";

const invitation = {
    invitation_id: invitationId,
    list_id: listId,
    list_name: "Test & <list>",
    recipient_email: recipientEmail,
    sender_email: senderEmail,
    sender_display_name: "Test <sender>",
    expires_at: new Date(
        Date.now() + 7 * 86400000,
    ).toISOString(),
    attempted_at: new Date().toISOString(),
};

type MockOptions = {
    authenticated?: boolean;
    preparationError?: string;
    emailFailure?: boolean;
    recordingFailure?: boolean;
};

type RecordedRequest = {
    url: string;
    method: string;
    body: Record<string, unknown> | null;
};

async function withMockServices(
    options: MockOptions,
    test: (requests: RecordedRequest[]) => Promise<void>,
) {
    const environment: Record<string, string | undefined> = {
        SUPABASE_URL: "https://supabase.example.invalid",
        SUPABASE_PUBLISHABLE_KEYS:
            JSON.stringify({ default: "test-publishable-key" }),
        SUPABASE_SERVICE_ROLE_KEY: "test-service-role-key",
        RESEND_API_KEY: "test-resend-key",
        FIREBASE_SERVICE_ACCOUNT_B64: undefined,
    };

    const originalEnvironment = new Map<
        string,
        string | undefined
    >();

    const originalFetch = globalThis.fetch;
    const requests: RecordedRequest[] = [];

    try {
        for (const [key, value] of Object.entries(environment)) {
            originalEnvironment.set(key, Deno.env.get(key));

            if (value === undefined) {
                Deno.env.delete(key);
            } else {
                Deno.env.set(key, value);
            }
        }

        globalThis.fetch = async (
            input: RequestInfo | URL,
            init?: RequestInit,
        ): Promise<Response> => {
            const request = new Request(input, init);
            const url = new URL(request.url);

            const body = request.method === "POST"
                ? await request.json()
                : null;

            requests.push({
                url: request.url,
                method: request.method,
                body,
            });

            if (
                url.hostname === "supabase.example.invalid" &&
                url.pathname === "/auth/v1/user"
            ) {
                if (options.authenticated === false) {
                    return Response.json({
                        message: "Invalid session",
                    }, { status: 401 });
                }

                return Response.json({
                    id: senderId,
                    email: senderEmail,
                    aud: "authenticated",
                    role: "authenticated",
                    app_metadata: {},
                    user_metadata: {},
                    created_at: new Date().toISOString(),
                });
            }

            if (
                url.hostname === "supabase.example.invalid" &&
                url.pathname ===
                    "/rest/v1/rpc/prepare_list_invitation"
            ) {
                if (options.preparationError) {
                    return Response.json({
                        code: "P0001",
                        message: options.preparationError,
                        details: null,
                        hint: null,
                    }, { status: 400 });
                }

                return Response.json(invitation);
            }

            if (
                url.hostname === "api.resend.com" &&
                url.pathname === "/emails"
            ) {
                if (options.emailFailure) {
                    return Response.json({
                        message: "Simulated delivery failure",
                    }, { status: 503 });
                }

                return Response.json({
                    id: "test-email-id",
                });
            }

            if (
                url.hostname === "supabase.example.invalid" &&
                url.pathname ===
                    "/rest/v1/rpc/record_invitation_email_sent"
            ) {
                if (options.recordingFailure) {
                    return Response.json({
                        code: "P0001",
                        message: "Simulated recording failure",
                    }, { status: 400 });
                }

                return Response.json(true);
            }

            throw new Error(
                `Unexpected external request: ${request.url}`,
            );
        };

        await test(requests);
    } finally {
        globalThis.fetch = originalFetch;

        for (const [key, value] of originalEnvironment) {
            if (value === undefined) {
                Deno.env.delete(key);
            } else {
                Deno.env.set(key, value);
            }
        }
    }
}

function invitationRequest(
    body: Record<string, unknown> = {
        listId,
        email: recipientEmail,
    },
    origin = "https://app.golistgo.net",
    authenticated = true,
) {
    const headers = new Headers({
        "Content-Type": "application/json",
        Origin: origin,
    });

    if (authenticated) {
        headers.set(
            "Authorization",
            "Bearer test-user-token",
        );
    }

    return new Request(
        "https://edge.example.invalid/invite-list",
        {
            method: "POST",
            headers,
            body: JSON.stringify(body),
        },
    );
}

Deno.test("Invitation CORS permits approved browser origin", async () => {
    const response = await handleRequest(
        new Request(
            "https://edge.example.invalid/invite-list",
            {
                method: "OPTIONS",
                headers: {
                    Origin: "https://app.golistgo.net",
                },
            },
        ),
    );

    equal(response.status, 204);

    equal(
        response.headers.get("Access-Control-Allow-Origin"),
        "https://app.golistgo.net",
    );
});

Deno.test("Invitation CORS rejects unapproved origin", async () => {
    const response = await handleRequest(
        invitationRequest(
            { listId, email: recipientEmail },
            "https://unapproved.example.invalid",
        ),
    );

    equal(response.status, 403);

    equal(
        response.headers.get("Access-Control-Allow-Origin"),
        null,
    );
});

Deno.test("Invitation requires authentication", async () => {
    await withMockServices({}, async (requests) => {
        const response = await handleRequest(
            invitationRequest(
                { listId, email: recipientEmail },
                "https://app.golistgo.net",
                false,
            ),
        );

        equal(response.status, 401);
        equal(requests.length, 0);
    });
});

Deno.test("Invalid session cannot prepare invitation", async () => {
    await withMockServices({
        authenticated: false,
    }, async (requests) => {
        const response = await handleRequest(
            invitationRequest(),
        );

        equal(response.status, 401);
        equal(requests.length, 1);
    });
});

Deno.test("Invalid list identifier is rejected", async () => {
    await withMockServices({}, async (requests) => {
        const response = await handleRequest(
            invitationRequest({
                listId: "invalid",
                email: recipientEmail,
            }),
        );

        equal(response.status, 400);

        assert(
            !requests.some(r =>
                r.url.includes("/rpc/")
            ),
            "Invalid request reached database authority",
        );
    });
});

Deno.test("Invitation uses verified sender and universal email", async () => {
    await withMockServices({}, async (requests) => {
        const response = await handleRequest(
            invitationRequest({
                listId,
                email: recipientEmail.toUpperCase(),
                senderId: crypto.randomUUID(),
                senderEmail: "spoofed@example.invalid",
            }),
        );

        equal(response.status, 200);

        const result = await response.json();

        equal(result.invitationId, invitationId);
        equal(result.emailAccepted, true);
        equal(result.emailStatusRecorded, true);

        const preparation = requests.find(r =>
            r.url.endsWith("/prepare_list_invitation")
        );

        equal(preparation?.body?.p_sender_id, senderId);
        equal(preparation?.body?.p_email, recipientEmail);
        equal(preparation?.body?.p_resend_invitation_id, null);

        const email = requests.find(r =>
            r.url === "https://api.resend.com/emails"
        );

        assert(email?.body, "Invitation email missing");

        equal(
            email.body.from,
            "GoListGo <notifications@golistgo.net>",
        );

        equal(
            email.body.reply_to,
            "no-reply@reply.golistgo.net",
        );

        equal(
            email.body.subject,
            "You've been invited to share a list on GoListGo",
        );

        equal(
            JSON.stringify(email.body.to),
            JSON.stringify([recipientEmail]),
        );

        const html = String(email.body.html);
        const text = String(email.body.text);

        assert(
            html.includes("Test &lt;sender&gt;"),
            "Sender HTML was not escaped",
        );

        assert(
            html.includes("Test &amp; &lt;list&gt;"),
            "List HTML was not escaped",
        );

        assert(
            text.includes(senderEmail),
            "Verified sender email missing",
        );

        assert(
            !text.includes("spoofed@example.invalid"),
            "Client-supplied sender identity was trusted",
        );

        assert(
            text.includes(
                `https://app.golistgo.net/invite?id=${invitationId}`,
            ),
            "Universal invitation link missing",
        );

        assert(
            text.includes(recipientEmail),
            "Invited account instructions missing",
        );

        const recording = requests.find(r =>
            r.url.endsWith("/record_invitation_email_sent")
        );

        equal(
            recording?.body?.p_invitation_id,
            invitationId,
        );

        equal(
            recording?.body?.p_attempted_at,
            invitation.attempted_at,
        );
    });
});

Deno.test("Resend uses existing invitation identifier", async () => {
    await withMockServices({}, async (requests) => {
        const response = await handleRequest(
            invitationRequest({
                listId,
                email: recipientEmail,
                resendInvitationId: invitationId,
            }),
        );

        equal(response.status, 200);

        const preparation = requests.find(r =>
            r.url.endsWith("/prepare_list_invitation")
        );

        equal(
            preparation?.body?.p_resend_invitation_id,
            invitationId,
        );
    });
});

Deno.test("Rate-limited invitation sends no email", async () => {
    await withMockServices({
        preparationError: "Daily invitation limit reached",
    }, async (requests) => {
        const response = await handleRequest(
            invitationRequest(),
        );

        equal(response.status, 429);

        const result = await response.json();
        equal(result.code, "RATE_LIMITED");

        assert(
            !requests.some(r =>
                r.url.includes("api.resend.com")
            ),
            "Rate-limited invitation reached email service",
        );
    });
});

Deno.test("Blocked invitation sends no email", async () => {
    await withMockServices({
        preparationError: "Invitation cannot be sent",
    }, async (requests) => {
        const response = await handleRequest(
            invitationRequest(),
        );

        equal(response.status, 403);

        assert(
            !requests.some(r =>
                r.url.includes("api.resend.com")
            ),
            "Blocked invitation reached email service",
        );
    });
});

Deno.test("Email failure preserves created invitation", async () => {
    await withMockServices({
        emailFailure: true,
    }, async (requests) => {
        const response = await handleRequest(
            invitationRequest(),
        );

        equal(response.status, 200);

        const result = await response.json();

        equal(result.invitationId, invitationId);
        equal(result.emailAccepted, false);
        equal(result.emailStatusRecorded, false);

        assert(
            !requests.some(r =>
                r.url.endsWith("/record_invitation_email_sent")
            ),
            "Failed email was recorded as successful",
        );
    });
});

Deno.test("Email recording failure is reported separately", async () => {
    await withMockServices({
        recordingFailure: true,
    }, async () => {
        const response = await handleRequest(
            invitationRequest(),
        );

        equal(response.status, 200);

        const result = await response.json();

        equal(result.invitationId, invitationId);
        equal(result.emailAccepted, true);
        equal(result.emailStatusRecorded, false);
    });
});