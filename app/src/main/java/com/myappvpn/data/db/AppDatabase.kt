package com.myappvpn.data.db

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.myappvpn.data.model.ServerProfile

@Database(
    entities = [ServerProfile::class, ServerHealthRow::class],
    version = 8,
    exportSchema = false
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun serverDao(): ServerDao
    abstract fun serverHealthDao(): ServerHealthDao

    companion object {
        val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE servers ADD COLUMN validationState TEXT NOT NULL DEFAULT 'UNTESTED'")
                db.execSQL("ALTER TABLE servers ADD COLUMN lastValidatedAt INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE servers ADD COLUMN medianLatencyMs INTEGER NOT NULL DEFAULT -1")
                db.execSQL("ALTER TABLE servers ADD COLUMN pingCount INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE servers ADD COLUMN consecutiveFailures INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE servers ADD COLUMN handshakeOk INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE servers ADD COLUMN verifiedAt INTEGER NOT NULL DEFAULT 0")
            }
        }

        /** v6: Hysteria2 support — every existing row is a VLESS server. Ids/stats/pin untouched. */
        val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE servers ADD COLUMN protocol TEXT NOT NULL DEFAULT 'vless'")
            }
        }

        /**
         * v7 (2.4.0 Auto balancer): every statement of [MIGRATION_6_7]. Additive only — existing
         * rows keep ids / stats / pin; they get subRank = UNRANKED until the next refresh ranks
         * them. The server_health DDL must match what Room generates for [ServerHealthRow]
         * exactly (column order, types, NOT NULL, composite PRIMARY KEY) or Room's schema
         * validation fails at open.
         */
        val MIGRATION_6_7_SQL: List<String> = listOf(
            "ALTER TABLE servers ADD COLUMN subRank INTEGER NOT NULL DEFAULT ${ServerProfile.UNRANKED}",
            "CREATE TABLE IF NOT EXISTS `server_health` (`netKey` TEXT NOT NULL, `serverId` TEXT NOT NULL, " +
                "`consecutiveFailures` INTEGER NOT NULL, `lastFailAt` INTEGER NOT NULL, " +
                "`lastSuccessAt` INTEGER NOT NULL, PRIMARY KEY(`netKey`, `serverId`))",
        )

        val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                MIGRATION_6_7_SQL.forEach { db.execSQL(it) }
            }
        }

        /** v8: per-network micro-probe results and smoothed quality metrics. */
        val MIGRATION_7_8_SQL: List<String> = listOf(
            "ALTER TABLE server_health ADD COLUMN lastProbeAt INTEGER NOT NULL DEFAULT 0",
            "ALTER TABLE server_health ADD COLUMN lastProbeSuccessAt INTEGER NOT NULL DEFAULT 0",
            "ALTER TABLE server_health ADD COLUMN lastProbeLatencyMs INTEGER NOT NULL DEFAULT -1",
            "ALTER TABLE server_health ADD COLUMN meanProbeLatencyMs INTEGER NOT NULL DEFAULT -1",
            "ALTER TABLE server_health ADD COLUMN jitterMs INTEGER NOT NULL DEFAULT 0",
            "ALTER TABLE server_health ADD COLUMN firstDataMs INTEGER NOT NULL DEFAULT -1",
            "ALTER TABLE server_health ADD COLUMN probeSuccessCount INTEGER NOT NULL DEFAULT 0",
            "ALTER TABLE server_health ADD COLUMN probeFailureCount INTEGER NOT NULL DEFAULT 0",
            "ALTER TABLE server_health ADD COLUMN probeFailureRatePermille INTEGER NOT NULL DEFAULT 0",
            "ALTER TABLE server_health ADD COLUMN lastProbeSucceeded INTEGER NOT NULL DEFAULT 0",
        )

        val MIGRATION_7_8 = object : Migration(7, 8) {
            override fun migrate(db: SupportSQLiteDatabase) {
                MIGRATION_7_8_SQL.forEach { db.execSQL(it) }
            }
        }

        /** Every migration, for the database builder (and tests). */
        val ALL_MIGRATIONS: Array<Migration> get() = arrayOf(MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7, MIGRATION_7_8)
    }
}
