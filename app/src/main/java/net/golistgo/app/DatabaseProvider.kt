package net.golistgo.app

import android.content.Context
import androidx.room3.Room
import androidx.room3.migration.Migration
import androidx.sqlite.driver.AndroidSQLiteDriver
import androidx.sqlite.execSQL

internal object DatabaseProvider {
    @Volatile
    private var instance: GoListGoDatabase? = null

    fun get(context: Context): GoListGoDatabase =
        instance ?: synchronized(this) {
            instance ?: create(context).also {
                instance = it
            }
        }

    private fun create(context: Context): GoListGoDatabase =
        Room.databaseBuilder<GoListGoDatabase>(
            context = context.applicationContext,
            name = "jsimplelist.db"
        )
            .setDriver(AndroidSQLiteDriver())
            .addMigrations(
                MIGRATION_1_2,
                MIGRATION_2_3,
                MIGRATION_3_4,
                MIGRATION_4_5,
                MIGRATION_5_6,
                MIGRATION_6_7,
                MIGRATION_7_8,
                MIGRATION_8_9,
                MIGRATION_9_10,
                MIGRATION_10_11,
                MIGRATION_11_12,
                MIGRATION_12_13
            )
            .build()
}

private val MIGRATION_1_2 = object : Migration(1, 2) {
    override suspend fun migrate(
        connection: androidx.sqlite.SQLiteConnection
    ) {
        connection.execSQL(
            "ALTER TABLE lists ADD COLUMN onlineState TEXT NOT NULL DEFAULT 'LOCAL'"
        )
    }
}

private val MIGRATION_2_3 = object : Migration(2, 3) {
    override suspend fun migrate(
        connection: androidx.sqlite.SQLiteConnection
    ) {
        connection.execSQL(
            "ALTER TABLE items ADD COLUMN deletedAt INTEGER"
        )
    }
}

private val MIGRATION_3_4 = object : Migration(3, 4) {
    override suspend fun migrate(
        connection: androidx.sqlite.SQLiteConnection
    ) {
        connection.execSQL(
            "ALTER TABLE lists ADD COLUMN updatedAt INTEGER NOT NULL DEFAULT 0"
        )
        connection.execSQL(
            "UPDATE lists SET updatedAt = createdAt WHERE updatedAt = 0"
        )
    }
}

private val MIGRATION_4_5 = object : Migration(4, 5) {
    override suspend fun migrate(
        connection: androidx.sqlite.SQLiteConnection
    ) {
        connection.execSQL(
            """
            CREATE TABLE IF NOT EXISTS list_accounts (
                listId TEXT NOT NULL,
                accountId TEXT NOT NULL,
                onlineState TEXT NOT NULL,
                PRIMARY KEY (listId, accountId),
                FOREIGN KEY (listId)
                    REFERENCES lists(id)
                    ON DELETE CASCADE
            )
            """.trimIndent()
        )
        connection.execSQL(
            "CREATE INDEX IF NOT EXISTS index_list_accounts_listId " +
                "ON list_accounts(listId)"
        )
        connection.execSQL(
            "CREATE INDEX IF NOT EXISTS index_list_accounts_accountId " +
                "ON list_accounts(accountId)"
        )
    }
}

private val MIGRATION_5_6 = object : Migration(5, 6) {
    override suspend fun migrate(
        connection: androidx.sqlite.SQLiteConnection
    ) {
        connection.execSQL(
            "ALTER TABLE items ADD COLUMN createdByUserId TEXT"
        )
        connection.execSQL(
            "ALTER TABLE items ADD COLUMN updatedByUserId TEXT"
        )
    }
}

private val MIGRATION_6_7 = object : Migration(6, 7) {
    override suspend fun migrate(
        connection: androidx.sqlite.SQLiteConnection
    ) {
        connection.execSQL(
            """
            CREATE TABLE IF NOT EXISTS pending_reorders (
                operationId TEXT NOT NULL PRIMARY KEY,
                listId TEXT NOT NULL,
                accountId TEXT NOT NULL,
                expectedRevision INTEGER,
                movedItemId TEXT NOT NULL,
                beforeItemId TEXT,
                afterItemId TEXT,
                baseOrderJson TEXT NOT NULL,
                targetOrderJson TEXT NOT NULL,
                createdAt INTEGER NOT NULL,
                state TEXT NOT NULL,
                attemptCount INTEGER NOT NULL,
                lastAttemptAt INTEGER,
                FOREIGN KEY (listId)
                    REFERENCES lists(id)
                    ON DELETE CASCADE
            )
            """.trimIndent()
        )
        connection.execSQL(
            "CREATE INDEX IF NOT EXISTS index_pending_reorders_listId " +
                "ON pending_reorders(listId)"
        )
        connection.execSQL(
            "CREATE INDEX IF NOT EXISTS index_pending_reorders_accountId_listId_createdAt " +
                "ON pending_reorders(accountId, listId, createdAt)"
        )
    }
}

private val MIGRATION_7_8 = object : Migration(7, 8) {
    override suspend fun migrate(
        connection: androidx.sqlite.SQLiteConnection
    ) {
        connection.execSQL(
            "ALTER TABLE pending_reorders " +
                "ADD COLUMN movedCompleted INTEGER"
        )
    }
}

private val MIGRATION_8_9 = object : Migration(8, 9) {
    override suspend fun migrate(
        connection: androidx.sqlite.SQLiteConnection
    ) {
        connection.execSQL(
            """
            CREATE TABLE pending_item_operations (
                sequence INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                accountId TEXT NOT NULL,
                listId TEXT NOT NULL,
                itemId TEXT NOT NULL,
                kind TEXT NOT NULL,
                updatedAt INTEGER NOT NULL,
                description TEXT,
                quantityChanged INTEGER NOT NULL,
                quantity INTEGER,
                completed INTEGER,
                position INTEGER,
                createdAt INTEGER,
                FOREIGN KEY (listId) REFERENCES lists(id) ON DELETE CASCADE
            )
            """.trimIndent()
        )
        connection.execSQL(
            "CREATE INDEX index_pending_item_operations_listId " +
                "ON pending_item_operations(listId)"
        )
        connection.execSQL(
            "CREATE INDEX index_pending_item_operations_accountId_listId_sequence " +
                "ON pending_item_operations(accountId, listId, sequence)"
        )
    }
}

private val MIGRATION_9_10 = object : Migration(
    9,
    10
) {
    override suspend fun migrate(
        connection: androidx.sqlite.SQLiteConnection
    ) {
        connection.execSQL(
            "ALTER TABLE pending_item_operations " +
                "ADD COLUMN operationId TEXT NOT NULL DEFAULT ''"
        )

        connection.execSQL(
            """
            UPDATE pending_item_operations
            SET operationId =
                lower(hex(randomblob(4))) || '-' ||
                lower(hex(randomblob(2))) || '-4' ||
                substr(lower(hex(randomblob(2))), 2) || '-' ||
                substr('89ab', (random() & 3) + 1, 1) ||
                substr(lower(hex(randomblob(2))), 2) || '-' ||
                lower(hex(randomblob(6)))
            WHERE operationId = ''
            """.trimIndent()
        )

        connection.execSQL(
            "CREATE UNIQUE INDEX " +
                "index_pending_item_operations_operationId " +
                "ON pending_item_operations(operationId)"
        )
    }
}

private val MIGRATION_10_11 = object : Migration(
    10,
    11
) {
    override suspend fun migrate(
        connection: androidx.sqlite.SQLiteConnection
    ) {
        connection.execSQL(
            "ALTER TABLE pending_item_operations " +
                "ADD COLUMN deliverySequence INTEGER NOT NULL DEFAULT 0"
        )

        connection.execSQL(
            "ALTER TABLE pending_reorders " +
                "ADD COLUMN deliverySequence INTEGER NOT NULL DEFAULT 0"
        )

        connection.execSQL(
            """
            CREATE TABLE operation_sequence (
                id INTEGER NOT NULL PRIMARY KEY,
                lastSequence INTEGER NOT NULL
            )
            """.trimIndent()
        )

        connection.execSQL(
            """
            UPDATE pending_item_operations
            SET deliverySequence = sequence
            """.trimIndent()
        )

        connection.execSQL(
            """
            UPDATE pending_reorders
            SET deliverySequence =
                (
                    SELECT COALESCE(MAX(deliverySequence), 0)
                    FROM pending_item_operations
                ) +
                (
                    SELECT COUNT(*)
                    FROM pending_reorders AS earlier
                    WHERE earlier.createdAt < pending_reorders.createdAt
                       OR (
                           earlier.createdAt = pending_reorders.createdAt
                           AND earlier.operationId <= pending_reorders.operationId
                       )
                )
            """.trimIndent()
        )

        connection.execSQL(
            """
            INSERT INTO operation_sequence (
                id,
                lastSequence
            )
            VALUES (
                1,
                MAX(
                    (
                        SELECT COALESCE(MAX(deliverySequence), 0)
                        FROM pending_item_operations
                    ),
                    (
                        SELECT COALESCE(MAX(deliverySequence), 0)
                        FROM pending_reorders
                    )
                )
            )
            """.trimIndent()
        )

        connection.execSQL(
            "CREATE INDEX " +
                "index_pending_item_operations_accountId_listId_deliverySequence " +
                "ON pending_item_operations(accountId, listId, deliverySequence)"
        )

        connection.execSQL(
            "CREATE INDEX " +
                "index_pending_reorders_accountId_listId_deliverySequence " +
                "ON pending_reorders(accountId, listId, deliverySequence)"
        )
    }
}

private val MIGRATION_11_12 = object : Migration(
    11,
    12
) {
    override suspend fun migrate(
        connection: androidx.sqlite.SQLiteConnection
    ) {
        connection.execSQL(
            "ALTER TABLE pending_item_operations " +
                "ADD COLUMN originalOperationId TEXT"
        )
    }
}

private val MIGRATION_12_13 = object : Migration(
    12,
    13
) {
    override suspend fun migrate(
        connection: androidx.sqlite.SQLiteConnection
    ) {
        connection.execSQL(
            "ALTER TABLE list_accounts " +
                "ADD COLUMN snapshotVerified " +
                "INTEGER NOT NULL DEFAULT 0"
        )
    }
}
