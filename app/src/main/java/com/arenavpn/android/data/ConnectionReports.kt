package com.arenavpn.android.data

import android.content.Context
import androidx.work.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.util.UUID

/** Allowlisted diagnostics only. Never serialize VpnServer, raw logs, or share URIs here. */
object ConnectionReports {
    private lateinit var app: Context
    private val _status = MutableStateFlow("ยังไม่ได้เปิดบันทึก")
    val status = _status.asStateFlow()
    private val _enabled = MutableStateFlow(false)
    val enabled = _enabled.asStateFlow()
    private val prefs get() = app.getSharedPreferences("connection_reports", Context.MODE_PRIVATE)
    private val directory get() = File(app.noBackupFilesDir, "connection-reports").apply { mkdirs() }

    @Synchronized fun initialize(context: Context) {
        app = context.applicationContext
        _enabled.value = prefs.getBoolean("enabled", false)
        // Upgrade migration: revoke old auto-upload consent and cancel both legacy work names.
        prefs.edit().putBoolean("drive_sync", false).apply()
        WorkManager.getInstance(app).cancelUniqueWork("report-upload")
        WorkManager.getInstance(app).cancelUniqueWork("report-periodic")
        directory.listFiles()?.filter { it.extension == "tmp" }?.forEach { it.delete() }
        _status.value = "คิวรายงาน ${pending().size} รายการ"
    }

    @Synchronized fun setEnabled(value: Boolean) {
        _enabled.value = value
        prefs.edit().putBoolean("enabled", value).apply()
    }

    fun updateStatus(value: String) { _status.value = value }

    @Synchronized fun record(event: String, server: VpnServer? = null, mbps: Double? = null) {
        if (!::app.isInitialized || !_enabled.value) return
        runCatching {
            val salt = prefs.getString("salt", null) ?: UUID.randomUUID().toString().also {
                prefs.edit().putString("salt", it).apply()
            }
            val report = ReportPayload.create(event, server, mbps, salt,
                System.currentTimeMillis(), android.os.Build.VERSION.SDK_INT)
            // Private storage; one bounded, immutable file per report; no device/account identifiers.
            val target = File(directory, "${report.getString("reportId")}.json")
            val temporary = File(directory, "${target.name}.tmp")
            temporary.outputStream().use { output ->
                output.write(report.toString(2).toByteArray(Charsets.UTF_8))
                output.fd.sync()
            }
            check(temporary.renameTo(target)) { "Cannot commit report" }
            pending().sortedBy { it.lastModified() }.dropLast(200).forEach { it.delete() }
            _status.value = "คิวรายงาน ${pending().size} รายการ"
        }.onFailure { _status.value = "บันทึกรายงานไม่สำเร็จ" }
    }

    @Synchronized fun pending(): List<File> = directory.listFiles()?.filter { it.extension == "json" } ?: emptyList()
    @Synchronized fun clear() {
        pending().forEach { it.delete() }
        File(app.filesDir, "thvpn_diagnostic_report.json").delete() // superseded local report, never upload it
        _status.value = "ลบรายงานในเครื่องแล้ว (ไฟล์ที่เคยส่งออกแยกต้องลบเอง)"
    }
    @Synchronized fun acknowledge(file: File) { file.delete() }
    @Synchronized fun preview(): String = pending().sortedBy { it.lastModified() }.takeLast(5).joinToString("\n\n") { it.readText() }
        .ifBlank { "ยังไม่มีรายงาน" }

    /** Explicit user export only, no server URL, account or background upload. */
    @Synchronized fun exportJson(): String {
        val array = org.json.JSONArray()
        pending().sortedBy { it.lastModified() }.forEach { file ->
            runCatching { org.json.JSONObject(file.readText()) }.getOrNull()?.let { array.put(it) }
        }
        return org.json.JSONObject().put("schema", 1).put("reports", array).toString(2)
    }
}
