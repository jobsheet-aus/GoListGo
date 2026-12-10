// Shared Firebase authentication and data-message transport.

export type FirebaseServiceAccount = {
    project_id: string;
    client_email: string;
    private_key: string;
    token_uri?: string;
};

function base64UrlEncodeBytes(bytes: Uint8Array): string {
    let binary = "";

    for (const byte of bytes) {
        binary += String.fromCharCode(byte);
    }

    return btoa(binary)
        .replace(/\+/g, "-")
        .replace(/\//g, "_")
        .replace(/=+$/g, "");
}

function base64UrlEncodeText(value: string): string {
    return base64UrlEncodeBytes(
        new TextEncoder().encode(value)
    );
}

export function decodeBase64Json(
    encoded: string
): FirebaseServiceAccount {
    const json =
        new TextDecoder().decode(
            Uint8Array.from(
                atob(encoded),
                (character) => character.charCodeAt(0)
            )
        );

    const account = JSON.parse(json);

    if (
        !account ||
        typeof account.project_id !== "string" ||
        !account.project_id.trim() ||
        typeof account.client_email !== "string" ||
        !account.client_email.trim() ||
        typeof account.private_key !== "string" ||
        !account.private_key.trim()
    ) {
        throw new Error("Firebase service account is incomplete");
    }

    return account as FirebaseServiceAccount;
}

function pemToArrayBuffer(pem: string): ArrayBuffer {
    const base64 =
        pem
            .replace(
                "-----BEGIN PRIVATE KEY-----",
                ""
            )
            .replace(
                "-----END PRIVATE KEY-----",
                ""
            )
            .replace(/\s+/g, "");

    const bytes =
        Uint8Array.from(
            atob(base64),
            (character) => character.charCodeAt(0)
        );

    return bytes.buffer;
}

export async function createGoogleAccessToken(
    serviceAccount: FirebaseServiceAccount
): Promise<string> {
    const now =
        Math.floor(Date.now() / 1000);

    const header = {
        alg: "RS256",
        typ: "JWT",
    };

    const claims = {
        iss: serviceAccount.client_email,
        scope:
            "https://www.googleapis.com/auth/firebase.messaging",
        aud:
            serviceAccount.token_uri ??
            "https://oauth2.googleapis.com/token",
        iat: now,
        exp: now + 3600,
    };

    const encodedHeader =
        base64UrlEncodeText(
            JSON.stringify(header)
        );

    const encodedClaims =
        base64UrlEncodeText(
            JSON.stringify(claims)
        );

    const signingInput =
        `${encodedHeader}.${encodedClaims}`;

    const privateKey =
        await crypto.subtle.importKey(
            "pkcs8",
            pemToArrayBuffer(
                serviceAccount.private_key
            ),
            {
                name: "RSASSA-PKCS1-v1_5",
                hash: "SHA-256",
            },
            false,
            ["sign"]
        );

    const signature =
        await crypto.subtle.sign(
            "RSASSA-PKCS1-v1_5",
            privateKey,
            new TextEncoder().encode(
                signingInput
            )
        );

    const jwt =
        `${signingInput}.` +
        base64UrlEncodeBytes(
            new Uint8Array(signature)
        );

    const tokenResponse =
        await fetch(
            serviceAccount.token_uri ??
                "https://oauth2.googleapis.com/token",
            {
                method: "POST",
                headers: {
                    "Content-Type":
                        "application/x-www-form-urlencoded",
                },
                body: new URLSearchParams({
                    grant_type:
                        "urn:ietf:params:oauth:grant-type:jwt-bearer",
                    assertion: jwt,
                }),
                signal: AbortSignal.timeout(10000),
            }
        );

    if (!tokenResponse.ok) {
        const details =
            await tokenResponse.text();

        throw new Error(
            "Google OAuth token request failed: " +
            `${tokenResponse.status} ${details}`
        );
    }

    const tokenJson =
        await tokenResponse.json();

    if (
        typeof tokenJson.access_token !== "string" ||
        tokenJson.access_token.trim() === ""
    ) {
        throw new Error(
            "Google OAuth response did not contain an access token"
        );
    }

    return tokenJson.access_token;
}

export class FirebaseDeliveryError extends Error {
    constructor(
        public readonly status: number,
        public readonly unregistered: boolean,
    ) {
        super(`FCM send failed: HTTP ${status}`);
        this.name = "FirebaseDeliveryError";
    }
}


export function isUnregisteredFirebaseDevice(
    error: unknown,
): boolean {
    return error instanceof FirebaseDeliveryError
        && error.unregistered;
}


export async function sendFirebaseDataMessage(
    serviceAccount: FirebaseServiceAccount,
    accessToken: string,
    fid: string,
    data: Record<string, string>,
): Promise<void> {
    const response = await fetch(
        "https://fcm.googleapis.com/v1/projects/" +
            encodeURIComponent(serviceAccount.project_id) +
            "/messages:send",
        {
            method: "POST",
            headers: {
                Authorization: `Bearer ${accessToken}`,
                "Content-Type": "application/json",
            },
            body: JSON.stringify({
                message: {
                    fid,
                    data,
                    android: {
                        priority: "HIGH",
                    },
                },
            }),
            signal: AbortSignal.timeout(10000),
        },
    );

    if (!response.ok) {
        const result = await response.json()
            .catch(() => null);

        const details = result?.error?.details;

        const unregistered =
            response.status === 404
            && Array.isArray(details)
            && details.some(
                (detail: {
                    "@type"?: string;
                    errorCode?: string;
                }) =>
                    detail?.["@type"] ===
                        "type.googleapis.com/google.firebase.fcm.v1.FcmError"
                    && detail.errorCode === "UNREGISTERED",
            );

        throw new FirebaseDeliveryError(
            response.status,
            unregistered,
        );
    }
}
