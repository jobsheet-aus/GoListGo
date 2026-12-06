package net.golistgo.app

import android.content.Context
import org.json.JSONArray
import java.util.UUID

data class LegacySimpleListItem(
    val id: Long,
    val description: String,
    val quantity: Int? = null,
    val completed: Boolean = false
)

class GoListGoStore(context: Context) {
    private val preferences =
        context.getSharedPreferences("simple_list", Context.MODE_PRIVATE)

    fun hasLegacyLists(): Boolean =
        preferences.contains(KEY_TODO_ITEMS) ||
            preferences.contains(KEY_SHOPPING_ITEMS)

    fun loadItems(kind: ListKind): List<LegacySimpleListItem> {
        val raw = preferences.getString(itemsKey(kind), null) ?: return emptyList()

        return try {
            val array = JSONArray(raw)

            buildList {
                for (index in 0 until array.length()) {
                    val item = array.getJSONObject(index)

                    add(
                        LegacySimpleListItem(
                            id = item.getLong("id"),
                            description = item.getString("description"),
                            quantity = if (item.isNull("quantity")) {
                                null
                            } else {
                                item.getInt("quantity")
                            },
                            completed = item.optBoolean("completed", false)
                        )
                    )
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun loadFontScale(): Float =
        preferences.getFloat(KEY_FONT_SCALE, 1.0f)
            .coerceIn(MIN_FONT_SCALE, MAX_FONT_SCALE)

    fun saveFontScale(scale: Float) {
        preferences.edit()
            .putFloat(
                KEY_FONT_SCALE,
                scale.coerceIn(MIN_FONT_SCALE, MAX_FONT_SCALE)
            )
            .apply()
    }

    fun loadLastActiveListId(): String? =
        preferences.getString(KEY_LAST_ACTIVE_LIST_ID, null)

    fun saveLastActiveListId(listId: String) {
        preferences.edit()
            .putString(KEY_LAST_ACTIVE_LIST_ID, listId)
            .apply()
    }

    fun hasRequestedNotificationPermission(): Boolean =
        preferences.getBoolean(
            KEY_NOTIFICATION_PERMISSION_REQUESTED,
            false
        )

    fun markNotificationPermissionRequested() {
        preferences.edit()
            .putBoolean(
                KEY_NOTIFICATION_PERMISSION_REQUESTED,
                true
            )
            .apply()
    }

    fun loadActivePushUserId(): String? =
        preferences.getString(
            KEY_ACTIVE_PUSH_USER_ID,
            null
        )

    fun saveActivePushUserId(userId: String?) {
        preferences.edit().apply {
            if (userId == null) {
                remove(KEY_ACTIVE_PUSH_USER_ID)
            } else {
                putString(KEY_ACTIVE_PUSH_USER_ID, userId)
            }
        }.apply()
    }

    fun loadFirebaseInstallationId(): String? =
        preferences.getString(
            KEY_FIREBASE_INSTALLATION_ID,
            null
        )

    fun saveFirebaseInstallationId(
        installationId: String
    ) {
        preferences.edit()
            .putString(
                KEY_FIREBASE_INSTALLATION_ID,
                installationId
            )
            .apply()
    }

    fun clearFirebaseInstallationId() {
        preferences.edit()
            .remove(KEY_FIREBASE_INSTALLATION_ID)
            .apply()
    }

    fun loadOrCreateClientInstanceId(): String {
        val existing =
            preferences.getString(KEY_CLIENT_INSTANCE_ID, null)

        if (existing != null) {
            return existing
        }

        val generated = UUID.randomUUID().toString()

        preferences.edit()
            .putString(KEY_CLIENT_INSTANCE_ID, generated)
            .apply()

        return generated
    }

    fun loadPendingVerificationEmail(): String? =
        preferences.getString(KEY_PENDING_VERIFICATION_EMAIL, null)

    fun savePendingVerificationEmail(email: String?) {
        preferences.edit().apply {
            if (email == null) remove(KEY_PENDING_VERIFICATION_EMAIL)
            else putString(KEY_PENDING_VERIFICATION_EMAIL, email)
        }.apply()
    }

    fun loadPendingDeletedAccounts(): Set<String> =
        preferences.getStringSet(
            KEY_PENDING_DELETED_ACCOUNTS,
            emptySet()
        ).orEmpty().toSet()

    fun markPendingDeletedAccount(accountId: String): Boolean =
        synchronized(deletionRecoveryLock) {
            preferences.edit()
                .putStringSet(
                    KEY_PENDING_DELETED_ACCOUNTS,
                    loadPendingDeletedAccounts() + accountId
                )
                .commit()
        }

    fun clearPendingDeletedAccount(accountId: String): Boolean =
        synchronized(deletionRecoveryLock) {
            preferences.edit()
                .putStringSet(
                    KEY_PENDING_DELETED_ACCOUNTS,
                    loadPendingDeletedAccounts() - accountId
                )
                .commit()
        }

    private fun itemsKey(kind: ListKind): String =
        when (kind) {
            ListKind.TODO -> KEY_TODO_ITEMS
            ListKind.SHOPPING -> KEY_SHOPPING_ITEMS
            ListKind.DISCUSSION ->
                error("Discussion lists do not exist in legacy storage")
        }

    companion object {
        private val deletionRecoveryLock = Any()

        private const val KEY_PENDING_DELETED_ACCOUNTS =
            "pending_deleted_accounts"

        const val MIN_FONT_SCALE = 0.75f
        const val MAX_FONT_SCALE = 2.0f

        private const val KEY_PENDING_VERIFICATION_EMAIL = "pending_verification_email"
        private const val KEY_TODO_ITEMS = "todo_items"
        private const val KEY_SHOPPING_ITEMS = "shopping_items"
        private const val KEY_FONT_SCALE = "font_scale"
        private const val KEY_LAST_ACTIVE_LIST_ID = "last_active_list_id"
        private const val KEY_CLIENT_INSTANCE_ID = "client_instance_id"
        private const val KEY_FIREBASE_INSTALLATION_ID =
            "firebase_installation_id"
        private const val KEY_ACTIVE_PUSH_USER_ID =
            "active_push_user_id"
        private const val KEY_NOTIFICATION_PERMISSION_REQUESTED =
            "notification_permission_requested"
    }
}
