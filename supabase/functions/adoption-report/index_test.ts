import { handleRequest } from "./index.ts";
import type { Dependencies } from "./index.ts";

function assert(
    condition: unknown,
    message = "Assertion failed",
): asserts condition {
    if (!condition) {
        throw new Error(message);
    }
}

function request(
    body: string,
    secret: string | null = "test-secret",
    method = "POST",
): Request {
    const headers = new Headers({
        "Content-Type": "application/json",
    });

    if (secret !== null) {
        headers.set("X-Reporting-Secret", secret);
    }

    return new Request("https://example.test/adoption-report", {
        method,
        headers,
        body: method === "GET" ? undefined : body,
    });
}

function fixture() {
    const calls: number[] = [];

    const dependencies: Dependencies = {
        getSecret: () => "test-secret",
        getReport: async days => {
            calls.push(days);

            return {
                reporting_days: days,
                registered_accounts: 12,
                online_lists: 8,
            };
        },
    };

    return { calls, dependencies };
}

Deno.test("Adoption reporting accepts authorised requests", async () => {
    const { calls, dependencies } = fixture();

    for (const days of [1, 7, 30]) {
        const response = await handleRequest(
            request(JSON.stringify({ reporting_days: days })),
            dependencies,
        );

        assert(response.status === 200);
        assert(response.headers.get("Cache-Control") === "no-store");

        const body = await response.json();

        assert(body.reporting_days === days);
        assert(body.registered_accounts === 12);
        assert(body.online_lists === 8);
    }

    assert(calls.join(",") === "1,7,30");
});

Deno.test("Adoption reporting rejects unauthorised requests", async () => {
    const { calls, dependencies } = fixture();

    for (const secret of [null, "", "wrong-secret"]) {
        const response = await handleRequest(
            request('{"reporting_days":7}', secret),
            dependencies,
        );

        assert(response.status === 401);
    }

    assert(calls.length === 0);
});

Deno.test("Adoption reporting rejects unsupported methods", async () => {
    const { calls, dependencies } = fixture();

    for (const method of ["GET", "PUT", "DELETE", "OPTIONS"]) {
        const response = await handleRequest(
            request("{}", "test-secret", method),
            dependencies,
        );

        assert(response.status === 405);
    }

    assert(calls.length === 0);
});

Deno.test("Adoption reporting rejects invalid request bodies", async () => {
    const { calls, dependencies } = fixture();

    const bodies = [
        "",
        "{",
        "null",
        "[]",
        "{}",
        '{"reporting_days":null}',
        '{"reporting_days":0}',
        '{"reporting_days":-1}',
        '{"reporting_days":1.5}',
        '{"reporting_days":"7"}',
        '{"reporting_days":true}',
        '{"reporting_days":2147483648}',
    ];

    for (const body of bodies) {
        const response = await handleRequest(
            request(body),
            dependencies,
        );

        assert(response.status === 400, `Accepted: ${body}`);
    }

    assert(calls.length === 0);
});

Deno.test("Adoption reporting fails closed without a secret", async () => {
    const { calls, dependencies } = fixture();

    dependencies.getSecret = () => undefined;

    const response = await handleRequest(
        request('{"reporting_days":7}'),
        dependencies,
    );

    assert(response.status === 500);
    assert(calls.length === 0);
});

Deno.test("Adoption reporting conceals database errors", async () => {
    const { dependencies } = fixture();

    dependencies.getReport = async () => {
        throw new Error("Sensitive internal database error");
    };

    const response = await handleRequest(
        request('{"reporting_days":7}'),
        dependencies,
    );

    assert(response.status === 500);
    assert(response.headers.get("Cache-Control") === "no-store");

    const body = await response.json();

    assert(body.error === "Could not retrieve adoption report");
    assert(!JSON.stringify(body).includes("Sensitive"));
});
