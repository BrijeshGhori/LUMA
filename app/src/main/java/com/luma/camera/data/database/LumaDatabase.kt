package com.luma.camera.data.database

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        MediaEntity::class,
        EditProjectEntity::class,
        UserLookEntity::class,
    ],
    version = 3,
    exportSchema = true,
)
abstract class LumaDatabase : RoomDatabase() {
    abstract fun mediaDao(): MediaDao
    abstract fun editProjectDao(): EditProjectDao
    abstract fun userLookDao(): UserLookDao

    companion object {
        private const val DATABASE_NAME = "luma_media.db"

        private val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE media_items ADD COLUMN is_favorite INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE media_items ADD COLUMN last_edited_at_ms INTEGER")
            }
        }

        private val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE media_items ADD COLUMN parent_media_id INTEGER")
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS edit_projects (
                        media_id INTEGER NOT NULL PRIMARY KEY,
                        media_type TEXT NOT NULL,
                        state_json TEXT NOT NULL,
                        baseline_json TEXT NOT NULL,
                        is_draft INTEGER NOT NULL,
                        active_history_index INTEGER NOT NULL,
                        history_json TEXT NOT NULL,
                        updated_at_ms INTEGER NOT NULL
                    )
                    """.trimIndent(),
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS user_looks (
                        id TEXT NOT NULL PRIMARY KEY,
                        name TEXT NOT NULL,
                        family TEXT NOT NULL,
                        description TEXT NOT NULL,
                        tags_json TEXT NOT NULL,
                        base_preset_id TEXT NOT NULL,
                        look_json TEXT NOT NULL,
                        default_intensity REAL NOT NULL,
                        created_at_ms INTEGER NOT NULL
                    )
                    """.trimIndent(),
                )
            }
        }

        fun create(context: Context): LumaDatabase =
            Room.databaseBuilder(
                context.applicationContext,
                LumaDatabase::class.java,
                DATABASE_NAME,
            )
                .addMigrations(MIGRATION_1_2, MIGRATION_2_3)
                .build()
    }
}
