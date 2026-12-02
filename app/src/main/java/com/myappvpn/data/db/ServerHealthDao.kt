package com.myappvpn.data.db

import androidx.room.Dao
import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction

/**
 * DB v8: per-network server health (see [com.myappvpn.data.repository.ServerHealthLedger]).
 * One row per (network key, server id). Not linked to `servers` by a foreign key on purpose: a
 * server that drops out of a subscription and comes back keeps its history; old rows are pruned
 * by age instead.
 */
@Entity(tableName = "server_health", primaryKeys = ["netKey", "serverId"])
data class ServerHealthRow(
    val netKey: String,
    val serverId: String,
    val consecutiveFailures: Int = 0,
    val lastFailAt: Long = 0L,
    val lastSuccessAt: Long = 0L,
    @ColumnInfo(defaultValue = "0") val lastProbeAt: Long = 0L,
    @ColumnInfo(defaultValue = "0") val lastProbeSuccessAt: Long = 0L,
    @ColumnInfo(defaultValue = "-1") val lastProbeLatencyMs: Int = -1,
    @ColumnInfo(defaultValue = "-1") val meanProbeLatencyMs: Int = -1,
    @ColumnInfo(defaultValue = "0") val jitterMs: Int = 0,
    @ColumnInfo(defaultValue = "-1") val firstDataMs: Int = -1,
    @ColumnInfo(defaultValue = "0") val probeSuccessCount: Int = 0,
    @ColumnInfo(defaultValue = "0") val probeFailureCount: Int = 0,
    @ColumnInfo(defaultValue = "0") val probeFailureRatePermille: Int = 0,
    @ColumnInfo(defaultValue = "0") val lastProbeSucceeded: Boolean = false,
)

@Dao
abstract class ServerHealthDao {

    @Query("SELECT * FROM server_health WHERE netKey = :netKey AND serverId = :serverId LIMIT 1")
    abstract suspend fun get(netKey: String, serverId: String): ServerHealthRow?

    @Query("SELECT * FROM server_health WHERE netKey = :netKey")
    abstract suspend fun forNetwork(netKey: String): List<ServerHealthRow>

    @Query(
        "SELECT serverId FROM server_health WHERE netKey = :netKey AND lastSuccessAt > :since " +
            "AND lastSuccessAt >= lastFailAt ORDER BY lastSuccessAt DESC"
    )
    abstract suspend fun recentSuccesses(netKey: String, since: Long): List<String>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract suspend fun upsert(row: ServerHealthRow)

    /** Drops rows only when failure, app-success, and probe-event timestamps all predate [before]. */
    @Query("DELETE FROM server_health WHERE lastFailAt < :before AND lastSuccessAt < :before AND lastProbeAt < :before")
    abstract suspend fun pruneOlderThan(before: Long)

    @Transaction
    open suspend fun recordSuccess(netKey: String, serverId: String, atMs: Long) {
        val old = get(netKey, serverId)
        val row = old ?: ServerHealthRow(netKey, serverId)
        val successIsCurrent = atMs > row.lastFailAt && atMs > row.lastProbeAt
        upsert(
            row.copy(
                consecutiveFailures = if (successIsCurrent) 0 else row.consecutiveFailures,
                lastSuccessAt = maxOf(atMs, row.lastSuccessAt),
            ),
        )
    }

    @Transaction
    open suspend fun recordProbe(
        netKey: String,
        serverId: String,
        succeeded: Boolean,
        latencyMs: Int,
        firstDataMs: Int,
        atMs: Long,
    ) {
        val old = get(netKey, serverId) ?: ServerHealthRow(netKey, serverId)
        val latency = latencyMs.takeIf { it > 0 } ?: -1
        // Equal millisecond timestamps are ambiguous; keep the already-persisted verdict rather
        // than letting a completion-order race overwrite it.
        val latestProbeEvent = atMs > old.lastProbeAt
        val clearsFailureStreak = succeeded && atMs > old.lastFailAt && latestProbeEvent
        val incrementsFailureStreak = !succeeded && atMs > old.lastFailAt && atMs > old.lastSuccessAt && latestProbeEvent
        val oldMean = old.meanProbeLatencyMs
        val newMean = if (latestProbeEvent && succeeded && latency > 0) {
            if (oldMean <= 0) latency else ((oldMean * 3L + latency) / 4L).toInt()
        } else oldMean
        val newJitter = if (latestProbeEvent && succeeded && latency > 0 && oldMean > 0) {
            ((old.jitterMs * 3L + kotlin.math.abs(latency - oldMean)) / 4L).toInt().coerceAtLeast(0)
        } else old.jitterMs
        // Update the EMA only for a non-stale event; old async probes must not skew current quality.
        val oldProbeCount = old.probeSuccessCount + old.probeFailureCount
        val sampleFailureRate = if (succeeded) 0 else 1_000
        val newFailureRate = if (!latestProbeEvent) old.probeFailureRatePermille
            else if (oldProbeCount == 0) sampleFailureRate
            else (old.probeFailureRatePermille * 3 + sampleFailureRate) / 4
        upsert(
            old.copy(
                consecutiveFailures = when {
                    clearsFailureStreak -> 0
                    incrementsFailureStreak -> (old.consecutiveFailures + 1).coerceAtMost(1_000)
                    else -> old.consecutiveFailures
                },
                lastFailAt = if (incrementsFailureStreak) maxOf(atMs, old.lastFailAt) else old.lastFailAt,
                lastProbeAt = maxOf(atMs, old.lastProbeAt),
                lastProbeSuccessAt = if (latestProbeEvent && succeeded) maxOf(atMs, old.lastProbeSuccessAt) else old.lastProbeSuccessAt,
                lastProbeLatencyMs = if (latestProbeEvent) latency else old.lastProbeLatencyMs,
                meanProbeLatencyMs = newMean,
                jitterMs = newJitter,
                firstDataMs = if (latestProbeEvent && succeeded) firstDataMs.takeIf { it >= 0 } ?: -1
                    else if (latestProbeEvent) -1 else old.firstDataMs,
                probeSuccessCount = if (latestProbeEvent && succeeded) (old.probeSuccessCount + 1).coerceAtMost(1_000_000) else old.probeSuccessCount,
                probeFailureCount = if (latestProbeEvent && !succeeded) (old.probeFailureCount + 1).coerceAtMost(1_000_000) else old.probeFailureCount,
                probeFailureRatePermille = newFailureRate.coerceIn(0, 1_000),
                lastProbeSucceeded = if (latestProbeEvent) succeeded else old.lastProbeSucceeded,
            ),
        )
    }

    @Transaction
    open suspend fun recordFailure(netKey: String, serverId: String, atMs: Long) {
        val old = get(netKey, serverId) ?: ServerHealthRow(netKey, serverId)
        // A delayed failure must not undo a newer successful event (app-path or probe).
        val failureIsCurrent = atMs > old.lastSuccessAt && atMs > old.lastProbeAt
        upsert(
            old.copy(
                consecutiveFailures = if (failureIsCurrent) (old.consecutiveFailures + 1).coerceAtMost(1_000)
                    else old.consecutiveFailures,
                lastFailAt = if (failureIsCurrent) maxOf(atMs, old.lastFailAt) else old.lastFailAt,
            ),
        )
    }
}
