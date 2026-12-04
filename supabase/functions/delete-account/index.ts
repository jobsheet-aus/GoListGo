import { createClient } from "npm:@supabase/supabase-js@2";
import { browserCors } from "../_shared/browserCors.ts";

export async function handleRequest(req: Request): Promise<Response> {
    const { headers, allowed } = browserCors(req);

    function respond(body: object, status = 200): Response {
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

    const authorization = req.headers.get("Authorization");

    if (!authorization) {
        return respond({ error: "Authentication required" }, 401);
    }

    const supabaseUrl = Deno.env.get("SUPABASE_URL");
    const publishableKeysJson =
        Deno.env.get("SUPABASE_PUBLISHABLE_KEYS");
    const secretKeysJson =
        Deno.env.get("SUPABASE_SECRET_KEYS");

    if (!supabaseUrl || !publishableKeysJson || !secretKeysJson) {
        return respond({ error: "Server configuration error" }, 500);
    }

    let applicationDataDeleted = false;

    try {
        const publishableKey =
            JSON.parse(publishableKeysJson).default;

        const secretKey =
            JSON.parse(secretKeysJson).default;

        if (!publishableKey || !secretKey) {
            return respond({ error: "Server configuration error" }, 500);
        }

        const userClient = createClient(
            supabaseUrl,
            publishableKey,
            {
                global: {
                    headers: {
                        Authorization: authorization,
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
        } = await userClient.auth.getUser();

        if (userError || !user) {
            return respond({ error: "Authentication required" }, 401);
        }

        const adminClient = createClient(
            supabaseUrl,
            secretKey,
            {
                auth: {
                    persistSession: false,
                    autoRefreshToken: false,
                },
            }
        );

        // The database derives account identity from auth.uid().
        // No caller-supplied account identifier is accepted.
        const { error: cleanupError } = await userClient
            .schema("jsimplelist")
            .rpc("delete_online_account_data");

        if (cleanupError) {
            console.error(
                "GoListGo account data cleanup failed",
                cleanupError.code
            );

            return respond({
                code: "CLEANUP_FAILED",
                error: "Could not confirm account data deletion",
            }, 500);
        }

        applicationDataDeleted = true;

        const { error: deleteUserError } =
            await adminClient.auth.admin.deleteUser(user.id);

        if (deleteUserError) {
            console.error(
                "GoListGo authentication account deletion failed",
                deleteUserError.code
            );

            return respond({
                code: "ACCOUNT_REMOVAL_INCOMPLETE",
                error: "Online account data was deleted, but account removal could not be completed",
            }, 500);
        }

        return respond({ deleted: true });
    } catch {
        console.error("GoListGo account deletion failed");

        if (applicationDataDeleted) {
            return respond({
                code: "ACCOUNT_REMOVAL_INCOMPLETE",
                error: "Online account data was deleted, but account removal could not be confirmed",
            }, 500);
        }

        return respond({
            code: "DELETION_UNCONFIRMED",
            error: "Could not confirm account deletion",
        }, 500);
    }
}

if (import.meta.main) {
    Deno.serve(handleRequest);
}