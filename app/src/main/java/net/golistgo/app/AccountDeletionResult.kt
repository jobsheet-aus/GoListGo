package net.golistgo.app

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

internal enum class AccountDeletionResult {
    DELETED,
    ACCOUNT_REMOVAL_INCOMPLETE,
    UNCONFIRMED
}

/**
 * Interprets the authoritative Edge Function response.
 *
 * Unknown, malformed and unsuccessful responses must
 * never be interpreted as confirmed account deletion.
 */
internal fun interpretAccountDeletionResponse(
    successful: Boolean,
    responseBody: String
): AccountDeletionResult {
    val response = try {
        Json.parseToJsonElement(responseBody)
            as? kotlinx.serialization.json.JsonObject
    } catch (_: IllegalArgumentException) {
        null
    }

    if (successful) {
        val deleted = response?.get("deleted") as? JsonPrimitive

        return if (
            deleted != null &&
            !deleted.isString &&
            deleted.booleanOrNull == true
        ) {
            AccountDeletionResult.DELETED
        } else {
            AccountDeletionResult.UNCONFIRMED
        }
    }

    val code = response?.get("code") as? JsonPrimitive

    return if (
        code?.content == "ACCOUNT_REMOVAL_INCOMPLETE"
    ) {
        AccountDeletionResult.ACCOUNT_REMOVAL_INCOMPLETE
    } else {
        AccountDeletionResult.UNCONFIRMED
    }
}
