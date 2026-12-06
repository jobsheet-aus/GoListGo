package net.golistgo.app

import androidx.room3.Database
import androidx.room3.RoomDatabase

@Database(
    entities = [
        ListEntity::class,
        ItemEntity::class,
        ListAccountEntity::class,
        PendingReorderEntity::class,
        PendingItemOperationEntity::class,
        OperationSequenceEntity::class
    ],
    version = 11
)
abstract class GoListGoDatabase : RoomDatabase() {
    abstract fun dao(): GoListGoDao
}
