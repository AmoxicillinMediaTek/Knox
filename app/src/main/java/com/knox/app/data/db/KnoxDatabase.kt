package com.knox.app.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        ChatEntity::class,
        MessageEntity::class,
        ProviderEntity::class,
        ModelEntity::class,
    ],
    version = 2,
    exportSchema = false,
)
abstract class KnoxDatabase : RoomDatabase() {
    abstract fun chatDao(): ChatDao
    abstract fun messageDao(): MessageDao
    abstract fun providerDao(): ProviderDao
    abstract fun modelDao(): ModelDao

    companion object {
        /** Adds the isCustom flag to models without touching existing rows. */
        private val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE models ADD COLUMN isCustom INTEGER NOT NULL DEFAULT 0")
            }
        }

        fun build(context: Context): KnoxDatabase = Room.databaseBuilder(
            context.applicationContext,
            KnoxDatabase::class.java,
            "knox.db",
        ).addMigrations(MIGRATION_1_2).build()
    }
}
