package com.marcorx6.library.data

import android.content.Context

internal data class BinLoaderTransferSnapshot(
    val fileName: String,
    val ps4Address: String,
    val status: String,
    val transferredBytes: Long,
    val totalBytes: Long,
    val startedAt: Long,
    val updatedAt: Long,
    val progressUpdatedAt: Long,
    val active: Boolean,
    val successful: Boolean?
)

/**
 * Small persistent bridge between the foreground BinLoader service and the
 * Downloads screen. It stores only transfer metadata, never source URLs,
 * cookies, or package contents.
 */
internal object BinLoaderTransferStore {
    private const val PREFS = "binloader_transfer_state"

    fun begin(context: Context, fileName: String, ps4Address: String) {
        prefs(context).edit()
            .putString("file_name", fileName)
            .putString("ps4_address", ps4Address)
            .putString("status", "جارٍ بدء جلسة BinLoader…")
            .putLong("transferred", 0L)
            .putLong("total", 0L)
            .putLong("started_at", System.currentTimeMillis())
            .putLong("updated_at", System.currentTimeMillis())
            .putLong("progress_updated_at", System.currentTimeMillis())
            .putBoolean("active", true)
            .putInt("result", 0)
            .apply()
    }

    fun updateStatus(context: Context, status: String) {
        prefs(context).edit()
            .putString("status", status)
            .putLong("updated_at", System.currentTimeMillis())
            .apply()
    }

    fun updateProgress(context: Context, transferred: Long, total: Long) {
        prefs(context).edit()
            .putLong("transferred", transferred.coerceAtLeast(0L))
            .putLong("total", total.coerceAtLeast(0L))
            .putLong("progress_updated_at", System.currentTimeMillis())
            .putLong("updated_at", System.currentTimeMillis())
            .apply()
    }

    fun finish(context: Context, successful: Boolean, status: String) {
        prefs(context).edit()
            .putString("status", status)
            .putBoolean("active", false)
            .putInt("result", if (successful) 1 else -1)
            .putLong("updated_at", System.currentTimeMillis())
            .apply()
    }

    fun snapshot(context: Context): BinLoaderTransferSnapshot? {
        val values = prefs(context)
        val startedAt = values.getLong("started_at", 0L)
        if (startedAt <= 0L) return null
        val updatedAt = values.getLong("updated_at", startedAt)
        if (System.currentTimeMillis() - updatedAt > 24L * 60L * 60L * 1000L) return null
        val result = values.getInt("result", 0)
        return BinLoaderTransferSnapshot(
            fileName = values.getString("file_name", "").orEmpty(),
            ps4Address = values.getString("ps4_address", "").orEmpty(),
            status = values.getString("status", "").orEmpty(),
            transferredBytes = values.getLong("transferred", 0L),
            totalBytes = values.getLong("total", 0L),
            startedAt = startedAt,
            updatedAt = updatedAt,
            progressUpdatedAt = values.getLong("progress_updated_at", startedAt),
            active = values.getBoolean("active", false),
            successful = when (result) { 1 -> true; -1 -> false; else -> null }
        )
    }

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
