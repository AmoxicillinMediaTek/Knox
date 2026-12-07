package com.knox.app.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [
        ChatEntity::class,
        MessageEntity::class,
        ProviderEntity::class,
        ModelEntity::class,
    ],
    version = 1,
    exportSchema = false,
)
abstract class KnoxDatabase : RoomDatabase() {
    abstract fun chatDao(): ChatDao
    abstract fun messageDao(): MessageDao
    abstract fun providerDao(): ProviderDao
    abstract fun modelDao(): ModelDao

    companion object {
        fun build(context: Context): KnoxDatabase = Room.databaseBuilder(
            context.applicationContext,
            KnoxDatabase::class.java,
            "knox.db",
        ).fallbackToDestructiveMigration(dropAllTables = true).build()
    }
}
