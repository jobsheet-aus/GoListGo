export async function authorised(
    supplied: string | null,
    expected: string,
): Promise<boolean> {
    if (!supplied || !expected) return false;

    const encoder = new TextEncoder();

    const key = await crypto.subtle.importKey(
        "raw",
        encoder.encode(expected),
        { name: "HMAC", hash: "SHA-256" },
        false,
        ["sign", "verify"],
    );

    const signature = await crypto.subtle.sign(
        "HMAC",
        key,
        encoder.encode(expected),
    );

    return await crypto.subtle.verify(
        "HMAC",
        key,
        signature,
        encoder.encode(supplied),
    );
}
