const ALLOWED_ORIGINS = new Set([
    "https://app.golistgo.net",
    "https://jslist.jobsheet.com.au",
]);

export function browserCors(req: Request): {
    headers: Headers;
    allowed: boolean;
} {
    const origin = req.headers.get("Origin");
    const allowed = origin === null || ALLOWED_ORIGINS.has(origin);

    const headers = new Headers({
        "Vary": "Origin",
        "Access-Control-Allow-Methods": "POST, OPTIONS",
        "Access-Control-Allow-Headers":
            "authorization, apikey, content-type, x-client-info",
        "Cache-Control": "no-store",
    });

    if (origin && allowed) {
        headers.set("Access-Control-Allow-Origin", origin);
    }

    return { headers, allowed };
}