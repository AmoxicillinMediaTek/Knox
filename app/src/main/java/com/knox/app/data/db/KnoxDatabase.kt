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
    version = 4,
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

        /** Adds per-chat workspaces and agent tool-call columns. */
        private val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE chats ADD COLUMN workspaceDirName TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE messages ADD COLUMN toolCallsJson TEXT")
                db.execSQL("ALTER TABLE messages ADD COLUMN toolCallId TEXT")
                db.execSQL("ALTER TABLE messages ADD COLUMN toolName TEXT")
                db.execSQL("ALTER TABLE messages ADD COLUMN toolArgsJson TEXT")
                db.execSQL("ALTER TABLE messages ADD COLUMN toolStatus TEXT")
            }
        }

        /** Adds nullable model-capability columns without touching existing rows. */
        private val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE models ADD COLUMN contextLength INTEGER")
                db.execSQL("ALTER TABLE models ADD COLUMN supportsVision INTEGER")
                db.execSQL("ALTER TABLE models ADD COLUMN supportsReasoning INTEGER")
                db.execSQL("ALTER TABLE models ADD COLUMN supportsTools INTEGER")
            }
        }

        fun build(context: Context): KnoxDatabase = Room.databaseBuilder(
            context.applicationContext,
            KnoxDatabase::class.java,
            "knox.db",
        ).addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4).build()
    }
}
