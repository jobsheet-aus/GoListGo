package net.golistgo.app

import java.net.URI
import java.net.URLDecoder
import java.util.Locale

internal data class InvitationLink(
    val id: String?
)

private val invitationUuidPattern = Regex(
    "[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}",
    RegexOption.IGNORE_CASE
)

internal fun normaliseInvitationId(value: String?): String? =
    value
        ?.takeIf { invitationUuidPattern.matches(it) }
        ?.lowercase(Locale.ROOT)

internal fun readInvitationLink(value: String?): InvitationLink? {
    if (value == null) return null

    val uri = try {
        URI(value)
    } catch (exception: Exception) {
        return null
    }

    if (!uri.scheme.equals("https", ignoreCase = true) ||
        !uri.host.equals("app.golistgo.net", ignoreCase = true) ||
        uri.userInfo != null ||
        (uri.port != -1 && uri.port != 443) ||
        uri.path?.trimEnd('/') != "/invite"
    ) {
        return null
    }

    val ids = try {
        uri.rawQuery.orEmpty()
            .split('&')
            .mapNotNull { parameter ->
                val name = URLDecoder.decode(
                    parameter.substringBefore('='),
                    "UTF-8"
                )

                if (name != "id") {
                    null
                } else {
                    URLDecoder.decode(
                        parameter.substringAfter('=', ""),
                        "UTF-8"
                    )
                }
            }
    } catch (exception: IllegalArgumentException) {
        return InvitationLink(null)
    }

    return InvitationLink(
        normaliseInvitationId(ids.singleOrNull())
    )
}
