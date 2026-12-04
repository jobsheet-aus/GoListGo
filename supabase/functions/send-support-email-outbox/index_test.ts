import {
    assert,
    assertEquals,
    assertRejects,
} from "jsr:@std/assert@1";

import {
    authorised,
    buildEmail,
    sendEmail,
    processJobs,
    handleRequest,
    type SupportEmailJob,
} from "./index.ts";

function fixture(
    fromSupport = false,
): SupportEmailJob {
    return {
        job_id: crypto.randomUUID(),
        delivery_token: crypto.randomUUID(),
        recipient_email: "recipient@example.invalid",
        from_support: fromSupport,
    };
}

Deno.test("Worker requires the correct secret", async () => {
    assert(await authorised("correct-secret", "correct-secret"));

    assert(!await authorised(null, "correct-secret"));
    assert(!await authorised("", "correct-secret"));
    assert(!await authorised("incorrect", "correct-secret"));
    assert(!await authorised("incorrect-secre", "correct-secret"));
    assert(!await authorised("anything", ""));
});

Deno.test("User receives a support reply notification", () => {
    const job = fixture(true);
    const email = buildEmail(job);

    assertEquals(email.to, [job.recipient_email]);

    assertEquals(
        email.from,
        "GoListGo <notifications@golistgo.net>",
    );

    assertEquals(
        email.reply_to,
        "no-reply@reply.golistgo.net",
    );

    assertEquals(
        email.subject,
        "You have a new GoListGo support reply",
    );

    assert(email.text.includes("https://app.golistgo.net/"));
    assert(email.text.includes("Account menu"));
    assert(email.html.includes("Open GoListGo"));
});

Deno.test("Staff receives an administrative inbox notification", () => {
    const email = buildEmail(fixture());

    assertEquals(
        email.subject,
        "New GoListGo support message",
    );

    assert(email.text.includes("Support administration"));
});

Deno.test("Notification contains no correspondence content", () => {
    const job = {
        ...fixture(),
        body: "Private correspondence",
        subject: "Private enquiry subject",
        sender_email: "private-sender@example.invalid",
    };

    const encoded = JSON.stringify(buildEmail(job));

    assert(!encoded.includes(job.body));
    assert(!encoded.includes(job.subject));
    assert(!encoded.includes(job.sender_email));
    assert(!encoded.includes(job.delivery_token));
});

Deno.test("Retries retain the permanent email idempotency key", async () => {
    const job = fixture();
    const keys: Array<string | null> = [];

    const request: typeof fetch = async (_, init) => {
        keys.push(
            new Headers(init?.headers).get("Idempotency-Key"),
        );

        return Response.json({
            id: "provider-email-id",
        });
    };

    await sendEmail(job, "test-key", request);

    await sendEmail(
        {
            ...job,
            delivery_token: crypto.randomUUID(),
        },
        "test-key",
        request,
    );

    assertEquals(keys, [
        `support-email/${job.job_id}`,
        `support-email/${job.job_id}`,
    ]);
});

Deno.test("Provider rejection is not reported as success", async () => {
    const request: typeof fetch = async () =>
        Response.json(
            { error: "Unavailable" },
            { status: 503 },
        );

    await assertRejects(
        () => sendEmail(fixture(), "test-key", request),
        Error,
        "HTTP 503",
    );
});

Deno.test("Unconfirmed provider acceptance is rejected", async () => {
    const request: typeof fetch = async () =>
        Response.json({});

    await assertRejects(
        () => sendEmail(fixture(), "test-key", request),
        Error,
        "Email acceptance could not be confirmed",
    );
});

Deno.test("Successful delivery records the matching job outcome", async () => {
    const job = fixture();

    const result = await processJobs(
        [job],
        async received => {
            assertEquals(received, job);
        },
        async (received, sent) => {
            assertEquals(received, job);
            assert(sent);
            return true;
        },
    );

    assertEquals(result, {
        processed: 1,
        sent: 1,
        failed: 0,
        unconfirmed: 0,
    });
});

Deno.test("Failed delivery records a retryable outcome", async () => {
    const job = fixture();

    const result = await processJobs(
        [job],
        async () => {
            throw new Error("Provider unavailable");
        },
        async (received, sent) => {
            assertEquals(received, job);
            assertEquals(sent, false);
            return true;
        },
    );

    assertEquals(result, {
        processed: 1,
        sent: 0,
        failed: 1,
        unconfirmed: 0,
    });
});

Deno.test("Acknowledgement failure does not report delivery as recorded", async () => {
    const result = await processJobs(
        [fixture()],
        async () => {},
        async () => {
            throw new Error("Database unavailable");
        },
    );

    assertEquals(result, {
        processed: 1,
        sent: 0,
        failed: 0,
        unconfirmed: 1,
    });
});

Deno.test("Lost delivery claim is treated as unconfirmed", async () => {
    const result = await processJobs(
        [fixture()],
        async () => {},
        async () => false,
    );

    assertEquals(result.unconfirmed, 1);
    assertEquals(result.sent, 0);
});

Deno.test("Worker continues after an individual job fails", async () => {
    const first = fixture();
    const second = fixture();

    const result = await processJobs(
        [first, second],
        async job => {
            if (job.job_id === first.job_id) {
                throw new Error("Provider unavailable");
            }
        },
        async () => true,
    );

    assertEquals(result, {
        processed: 2,
        sent: 1,
        failed: 1,
        unconfirmed: 0,
    });
});

Deno.test("Empty email queue performs no delivery operations", async () => {
    const result = await processJobs(
        [],
        async () => {
            throw new Error("Unexpected delivery");
        },
        async () => {
            throw new Error("Unexpected completion");
        },
    );

    assertEquals(result, {
        processed: 0,
        sent: 0,
        failed: 0,
        unconfirmed: 0,
    });
});

Deno.test("Worker rejects unsupported HTTP methods", async () => {
    const response = await handleRequest(
        new Request("https://example.invalid/worker"),
    );

    assertEquals(response.status, 405);
});

Deno.test("Worker rejects unauthorised requests", async () => {
    const name = "SUPPORT_EMAIL_WORKER_SECRET";
    const previous = Deno.env.get(name);

    try {
        Deno.env.set(name, "test-worker-secret");

        const response = await handleRequest(
            new Request("https://example.invalid/worker", {
                method: "POST",
                headers: {
                    "X-Worker-Secret": "incorrect-secret",
                },
            }),
        );

        assertEquals(response.status, 401);
    } finally {
        if (previous === undefined) {
            Deno.env.delete(name);
        } else {
            Deno.env.set(name, previous);
        }
    }
});