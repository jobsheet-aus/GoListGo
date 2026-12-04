import { handleRequest } from "./index.ts";

const endpoint = "https://edge.example.invalid/delete-account";

function assertEqual(actual: unknown, expected: unknown) {
    if (actual !== expected) {
        throw new Error(
            `Expected ${JSON.stringify(expected)}, got ${JSON.stringify(actual)}`
        );
    }
}

Deno.test("Account deletion permits production browser preflight", async () => {
    const origin = "https://app.golistgo.net";

    const response = await handleRequest(
        new Request(endpoint, {
            method: "OPTIONS",
            headers: { Origin: origin },
        })
    );

    assertEqual(response.status, 204);
    assertEqual(
        response.headers.get("Access-Control-Allow-Origin"),
        origin
    );
    assertEqual(
        response.headers.get("Access-Control-Allow-Methods"),
        "POST, OPTIONS"
    );
});

Deno.test("Account deletion preserves legacy browser origin", async () => {
    const origin = "https://jslist.jobsheet.com.au";

    const response = await handleRequest(
        new Request(endpoint, {
            method: "OPTIONS",
            headers: { Origin: origin },
        })
    );

    assertEqual(response.status, 204);
    assertEqual(
        response.headers.get("Access-Control-Allow-Origin"),
        origin
    );
});

Deno.test("Account deletion rejects unapproved origins", async () => {
    const response = await handleRequest(
        new Request(endpoint, {
            method: "POST",
            headers: {
                Origin: "https://unapproved.example.invalid",
            },
        })
    );

    assertEqual(response.status, 403);
    assertEqual(
        response.headers.get("Access-Control-Allow-Origin"),
        null
    );
});

Deno.test("Account deletion rejects unsupported methods", async () => {
    const response = await handleRequest(
        new Request(endpoint, { method: "GET" })
    );

    assertEqual(response.status, 405);
});

Deno.test("Account deletion requires authentication", async () => {
    const response = await handleRequest(
        new Request(endpoint, { method: "POST" })
    );

    assertEqual(response.status, 401);
});

Deno.test("Account deletion authentication errors include browser CORS", async () => {
    const origin = "https://app.golistgo.net";

    const response = await handleRequest(
        new Request(endpoint, {
            method: "POST",
            headers: { Origin: origin },
        })
    );

    assertEqual(response.status, 401);
    assertEqual(
        response.headers.get("Access-Control-Allow-Origin"),
        origin
    );
    assertEqual(response.headers.get("Cache-Control"), "no-store");
});