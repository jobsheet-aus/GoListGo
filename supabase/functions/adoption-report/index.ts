import { createClient } from "npm:@supabase/supabase-js@2";
import { authorised } from "../_shared/secretAuth.ts";

type Report = Record<string, unknown>;

export type Dependencies = {
    getSecret: () => string | undefined;
    getReport: (days: number) => Promise<Report>;
};

async function getReport(days: number): Promise<Report> {
    const url = Deno.env.get("SUPABASE_URL");
    const key = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY");

    if (!url || !key) {
        throw new Error("Missing database configuration");
    }

    const admin = createClient(url, key, {
        auth: {
            persistSession: false,
            autoRefreshToken: false,
        },
    }).schema("jsimplelist");

    const { data, error } = await admin.rpc(
        "get_adoption_report",
        { reporting_days: days },
    );

    if (
        error ||
        !data ||
        typeof data !== "object" ||
        Array.isArray(data) ||
        data.reporting_days !== days
    ) {
        throw new Error("Invalid adoption report");
    }

    return data as Report;
}

const defaults: Dependencies = {
    getSecret: () => Deno.env.get("ANALYTICS_REPORTING_SECRET"),
    getReport,
};

export async function handleRequest(
    req: Request,
    dependencies: Dependencies = defaults,
): Promise<Response> {
    function respond(
        body: Record<string, unknown>,
        status: number,
    ): Response {
        return Response.json(body, {
            status,
            headers: {
                "Cache-Control": "no-store",
            },
        });
    }

    if (req.method !== "POST") {
        return respond(
            { error: "Method not allowed" },
            405,
        );
    }

    const secret = dependencies.getSecret();

    if (!secret) {
        return respond(
            { error: "Server configuration error" },
            500,
        );
    }

    if (!await authorised(
        req.headers.get("X-Reporting-Secret"),
        secret,
    )) {
        return respond(
            { error: "Authentication required" },
            401,
        );
    }

    let body: unknown;

    try {
        body = await req.json();
    } catch {
        return respond(
            { error: "Invalid JSON request" },
            400,
        );
    }

    if (
        !body ||
        typeof body !== "object" ||
        Array.isArray(body)
    ) {
        return respond(
            { error: "Invalid reporting request" },
            400,
        );
    }

    const days = (body as Record<string, unknown>).reporting_days;

    if (
        typeof days !== "number" ||
        !Number.isInteger(days) ||
        days < 1 ||
        days > 2147483647
    ) {
        return respond(
            { error: "Reporting days must be a positive integer" },
            400,
        );
    }

    try {
        const report = await dependencies.getReport(days);

        return respond(report, 200);
    } catch {
        console.error("Adoption reporting failed");

        return respond(
            { error: "Could not retrieve adoption report" },
            500,
        );
    }
}

if (import.meta.main) {
    Deno.serve(req => handleRequest(req));
}
