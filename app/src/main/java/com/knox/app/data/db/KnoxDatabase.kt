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
        LocalModelEntity::class,
    ],
    version = 8,
    exportSchema = false,
)
abstract class KnoxDatabase : RoomDatabase() {
    abstract fun chatDao(): ChatDao
    abstract fun messageDao(): MessageDao
    abstract fun providerDao(): ProviderDao
    abstract fun modelDao(): ModelDao
    abstract fun localModelDao(): LocalModelDao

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

        /** Adds nullable generation-error and compaction columns without touching rows. */
        private val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE messages ADD COLUMN kind TEXT")
                db.execSQL("ALTER TABLE messages ADD COLUMN compactionState TEXT")
                db.execSQL("ALTER TABLE messages ADD COLUMN tokensBefore INTEGER")
                db.execSQL("ALTER TABLE messages ADD COLUMN promptTokens INTEGER")
                db.execSQL("ALTER TABLE messages ADD COLUMN completionTokens INTEGER")
                db.execSQL("ALTER TABLE messages ADD COLUMN errorKind TEXT")
                db.execSQL("ALTER TABLE messages ADD COLUMN errorMessage TEXT")
                db.execSQL("ALTER TABLE messages ADD COLUMN errorDetails TEXT")
            }
        }

        private val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """CREATE TABLE IF NOT EXISTS local_models (
                        id TEXT NOT NULL PRIMARY KEY,
                        displayName TEXT NOT NULL,
                        fileName TEXT NOT NULL,
                        sizeBytes INTEGER NOT NULL,
                        sourceType TEXT NOT NULL,
                        sourceUrl TEXT,
                        architecture TEXT NOT NULL DEFAULT '',
                        quantization TEXT NOT NULL DEFAULT 'GGUF',
                        sizeLabel TEXT NOT NULL DEFAULT '',
                        trainCtx INTEGER NOT NULL DEFAULT 0,
                        nCtx INTEGER NOT NULL DEFAULT 4096,
                        hasChatTemplate INTEGER NOT NULL DEFAULT 0,
                        isInstruct INTEGER NOT NULL DEFAULT 1,
                        status TEXT NOT NULL DEFAULT 'importing',
                        addedAt INTEGER NOT NULL,
                        generalName TEXT NOT NULL DEFAULT '',
                        blockCount INTEGER NOT NULL DEFAULT 0,
                        embeddingLength INTEGER NOT NULL DEFAULT 0,
                        headCount INTEGER NOT NULL DEFAULT 0,
                        headCountKv INTEGER NOT NULL DEFAULT 0,
                        chatTemplate TEXT NOT NULL DEFAULT '',
                        etag TEXT,
                        errorMessage TEXT
                    )""".trimIndent(),
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS index_local_models_addedAt ON local_models(addedAt)")
            }
        }

        /** Adds the UI-only write/edit diff column without touching existing rows. */
        private val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE messages ADD COLUMN toolMetaJson TEXT")
            }
        }

        /** Adds the tiny diff header summary so collapsed rows never read the JSON payload. */
        private val MIGRATION_7_8 = object : Migration(7, 8) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE messages ADD COLUMN toolMetaSummary TEXT")
            }
        }

        fun build(context: Context): KnoxDatabase = Room.databaseBuilder(
            context.applicationContext,
            KnoxDatabase::class.java,
            "knox.db",
        ).addMigrations(
            MIGRATION_1_2,
            MIGRATION_2_3,
            MIGRATION_3_4,
            MIGRATION_4_5,
            MIGRATION_5_6,
            MIGRATION_6_7,
            MIGRATION_7_8,
        ).build()
    }
}
