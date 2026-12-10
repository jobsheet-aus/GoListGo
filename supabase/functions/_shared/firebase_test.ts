import {
    decodeBase64Json,
    createGoogleAccessToken,
    sendFirebaseDataMessage,
    FirebaseDeliveryError,
    isUnregisteredFirebaseDevice,
} from "./firebase.ts";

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

function encodeAccount(account: object): string {
    return btoa(JSON.stringify(account));
}

const testAccount = {
    project_id: "golistgo-test",
    client_email: "firebase@example.invalid",
    private_key: "test-private-key",
};

Deno.test("Firebase decodes service-account configuration", () => {
    const account = decodeBase64Json(
        encodeAccount(testAccount),
    );

    equal(account.project_id, testAccount.project_id);
    equal(account.client_email, testAccount.client_email);
    equal(account.private_key, testAccount.private_key);
});

Deno.test("Firebase rejects incomplete service accounts", () => {
    for (const field of Object.keys(testAccount)) {
        const incomplete = {
            ...testAccount,
            [field]: "",
        };

        let rejected = false;

        try {
            decodeBase64Json(encodeAccount(incomplete));
        } catch {
            rejected = true;
        }

        assert(
            rejected,
            `Incomplete service account accepted: ${field}`,
        );
    }
});

Deno.test("Firebase signs a valid Google OAuth assertion", async () => {
    const originalFetch = globalThis.fetch;

    const keys = await crypto.subtle.generateKey(
        {
            name: "RSASSA-PKCS1-v1_5",
            modulusLength: 2048,
            publicExponent: new Uint8Array([1, 0, 1]),
            hash: "SHA-256",
        },
        true,
        ["sign", "verify"],
    );

    const exportedKey = await crypto.subtle.exportKey(
        "pkcs8",
        keys.privateKey,
    );

    const pem =
        "-----BEGIN PRIVATE KEY-----\n" +
        btoa(
            String.fromCharCode(
                ...new Uint8Array(exportedKey),
            ),
        ) +
        "\n-----END PRIVATE KEY-----";

    function decodeBase64Url(value: string): Uint8Array<ArrayBuffer> {
        const normalised = value
            .replaceAll("-", "+")
            .replaceAll("_", "/");

        const padded = normalised.padEnd(
            Math.ceil(normalised.length / 4) * 4,
            "=",
        );

        return Uint8Array.from(
            atob(padded),
            character => character.charCodeAt(0),
        );
    }

    let requestVerified = false;

    try {
        globalThis.fetch = async (input, init) => {
            const request = new Request(input, init);

            equal(
                request.url,
                "https://oauth2.googleapis.com/token",
            );

            equal(request.method, "POST");

            const body = new URLSearchParams(
                await request.text(),
            );

            equal(
                body.get("grant_type"),
                "urn:ietf:params:oauth:grant-type:jwt-bearer",
            );

            const assertion = body.get("assertion");

            assert(assertion, "OAuth assertion missing");

            const parts = assertion.split(".");

            equal(parts.length, 3);

            const [header, claims, signature] = parts;

            const decodedHeader = JSON.parse(
                new TextDecoder().decode(
                    decodeBase64Url(header),
                ),
            );

            const decodedClaims = JSON.parse(
                new TextDecoder().decode(
                    decodeBase64Url(claims),
                ),
            );

            equal(decodedHeader.alg, "RS256");
            equal(decodedHeader.typ, "JWT");

            equal(
                decodedClaims.iss,
                testAccount.client_email,
            );

            equal(
                decodedClaims.scope,
                "https://www.googleapis.com/auth/firebase.messaging",
            );

            equal(
                decodedClaims.aud,
                request.url,
            );

            equal(
                decodedClaims.exp - decodedClaims.iat,
                3600,
            );

            const valid = await crypto.subtle.verify(
                "RSASSA-PKCS1-v1_5",
                keys.publicKey,
                decodeBase64Url(signature),
                new TextEncoder().encode(
                    `${header}.${claims}`,
                ),
            );

            assert(valid, "OAuth assertion signature is invalid");

            requestVerified = true;

            return Response.json({
                access_token: "test-access-token",
                token_type: "Bearer",
                expires_in: 3600,
            });
        };

        const token = await createGoogleAccessToken({
            ...testAccount,
            private_key: pem,
        });

        equal(token, "test-access-token");

        assert(
            requestVerified,
            "OAuth request was not verified",
        );
    } finally {
        globalThis.fetch = originalFetch;
    }
});

Deno.test("Firebase preserves the supplied notification payload", async () => {
    const originalFetch = globalThis.fetch;

    const payload = {
        event_type: "list_invitation",
        recipient_user_id: crypto.randomUUID(),
        invitation_id: crypto.randomUUID(),
        list_id: crypto.randomUUID(),
        list_name: "Shopping",
        actor_display_name: "Test sender",
    };

    let requestVerified = false;

    try {
        globalThis.fetch = async (input, init) => {
            const request = new Request(input, init);

            equal(
                request.url,
                "https://fcm.googleapis.com/v1/projects/" +
                    "golistgo-test/messages:send",
            );

            equal(request.method, "POST");

            equal(
                request.headers.get("Authorization"),
                "Bearer test-access-token",
            );

            equal(
                request.headers.get("Content-Type"),
                "application/json",
            );

            const body = await request.json();

            equal(
                body.message.fid,
                "test-installation-id",
            );

            equal(
                JSON.stringify(body.message.data),
                JSON.stringify(payload),
            );

            equal(
                body.message.android.priority,
                "HIGH",
            );

            requestVerified = true;

            return Response.json({
                name: "test-message",
            });
        };

        await sendFirebaseDataMessage(
            testAccount,
            "test-access-token",
            "test-installation-id",
            payload,
        );

        assert(
            requestVerified,
            "FCM request was not verified",
        );
    } finally {
        globalThis.fetch = originalFetch;
    }
});

Deno.test("Firebase reports failed delivery without exposing response contents", async () => {
    const originalFetch = globalThis.fetch;

    try {
        globalThis.fetch = async () => {
            return Response.json({
                error: "Potentially sensitive response content",
            }, {
                status: 503,
            });
        };

        let failure: unknown;

        try {
            await sendFirebaseDataMessage(
                testAccount,
                "test-access-token",
                "test-installation-id",
                { event_type: "list_invitation" },
            );
        } catch (error) {
            failure = error;
        }

        assert(
            failure instanceof Error,
            "Failed FCM delivery was not reported",
        );

        equal(
            failure.message,
            "FCM send failed: HTTP 503",
        );
    } finally {
        globalThis.fetch = originalFetch;
    }
});

Deno.test(
    "Firebase distinguishes permanent device failure from other errors",
    async () => {
        const originalFetch = globalThis.fetch;

        const permanentDetails = [{
            "@type":
                "type.googleapis.com/google.firebase.fcm.v1.FcmError",
            errorCode: "UNREGISTERED",
        }];

        const cases = [
            {
                status: 404,
                body: {
                    error: {
                        details: permanentDetails,
                    },
                },
                unregistered: true,
            },
            {
                status: 404,
                body: {
                    error: {
                        status: "NOT_FOUND",
                    },
                },
                unregistered: false,
            },
            {
                status: 400,
                body: {
                    error: {
                        status: "INVALID_ARGUMENT",
                    },
                },
                unregistered: false,
            },
            {
                status: 503,
                body: {
                    error: {
                        status: "UNAVAILABLE",
                    },
                },
                unregistered: false,
            },
            {
                status: 429,
                body: {
                    error: {
                        status: "RESOURCE_EXHAUSTED",
                    },
                },
                unregistered: false,
            },
            {
                status: 401,
                body: {
                    error: {
                        status: "UNAUTHENTICATED",
                    },
                },
                unregistered: false,
            },
            {
                status: 503,
                body: {
                    error: {
                        details: permanentDetails,
                    },
                },
                unregistered: false,
            },
        ];

        try {
            for (const scenario of cases) {
                globalThis.fetch = async () =>
                    Response.json(
                        scenario.body,
                        { status: scenario.status },
                    );

                let failure: unknown;

                try {
                    await sendFirebaseDataMessage(
                        testAccount,
                        "test-access-token",
                        "test-installation-id",
                        { event_type: "list_updated" },
                    );
                } catch (error) {
                    failure = error;
                }

                assert(
                    failure instanceof FirebaseDeliveryError,
                    "Structured Firebase failure missing",
                );

                equal(
                    failure.status,
                    scenario.status,
                );

                equal(
                    isUnregisteredFirebaseDevice(failure),
                    scenario.unregistered,
                );

                equal(
                    failure.message,
                    `FCM send failed: HTTP ${scenario.status}`,
                );
            }
        } finally {
            globalThis.fetch = originalFetch;
        }
    },
);


Deno.test(
    "Firebase does not classify network failures as permanent device failures",
    async () => {
        const originalFetch = globalThis.fetch;

        try {
            globalThis.fetch = async () => {
                throw new TypeError("Network unavailable");
            };

            let failure: unknown;

            try {
                await sendFirebaseDataMessage(
                    testAccount,
                    "test-access-token",
                    "test-installation-id",
                    { event_type: "list_updated" },
                );
            } catch (error) {
                failure = error;
            }

            assert(
                failure instanceof Error,
                "Network failure was not propagated",
            );

            equal(
                isUnregisteredFirebaseDevice(failure),
                false,
            );
        } finally {
            globalThis.fetch = originalFetch;
        }
    },
);


Deno.test(
    "Firebase handles non-JSON provider errors conservatively",
    async () => {
        const originalFetch = globalThis.fetch;

        try {
            globalThis.fetch = async () =>
                new Response(
                    "Provider unavailable",
                    { status: 503 },
                );

            let failure: unknown;

            try {
                await sendFirebaseDataMessage(
                    testAccount,
                    "test-access-token",
                    "test-installation-id",
                    { event_type: "list_updated" },
                );
            } catch (error) {
                failure = error;
            }

            assert(
                failure instanceof FirebaseDeliveryError,
                "Structured provider failure missing",
            );

            equal(failure.status, 503);

            equal(
                isUnregisteredFirebaseDevice(failure),
                false,
            );
        } finally {
            globalThis.fetch = originalFetch;
        }
    },
);
