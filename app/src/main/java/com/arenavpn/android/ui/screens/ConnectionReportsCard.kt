package com.arenavpn.android.ui.screens

import android.net.ConnectivityManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.arenavpn.android.data.*
import com.arenavpn.android.service.TunnelSpeedProbe
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun ConnectionReportsCard() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val enabled by ConnectionReports.enabled.collectAsState()
    val status by ConnectionReports.status.collectAsState()
    var consent by remember { mutableStateOf(false) }
    var preview by remember { mutableStateOf<String?>(null) }
    var testing by remember { mutableStateOf(false) }
    var resultText by remember { mutableStateOf("") }
    val probe = remember { TunnelSpeedProbe() }
    DisposableEffect(Unit) { onDispose { probe.cancel() } }
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    val json = ConnectionReports.exportJson()
                    requireNotNull(context.contentResolver.openOutputStream(uri, "wt")).use { it.write(json.toByteArray(Charsets.UTF_8)) }
                }
                ConnectionReports.updateStatus("ส่งออกไฟล์แล้ว รายงานต้นฉบับยังอยู่ในเครื่อง")
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { ConnectionReports.updateStatus("ส่งออกไม่ได้ รายงานต้นฉบับยังอยู่ในเครื่อง") }
        }
    }
    Column(Modifier.fillMaxWidth().padding(vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("รายงานในเครื่อง • ไม่ต้องมีบัญชี", style = MaterialTheme.typography.titleMedium)
        Text("ไม่มีการส่งรายงานอัตโนมัติ ไม่ใช้ Google/Play Services เก็บสูงสุด 200 รายงาน ไม่เก็บรหัสผ่าน UUID Host/path จริง หรือประวัติเข้าเว็บ")
        Row {
            Checkbox(checked = enabled, onCheckedChange = { if (it) consent = true else ConnectionReports.setEnabled(false) })
            Text("บันทึกผลทดสอบในเครื่อง", Modifier.padding(top = 12.dp))
        }
        Text(status)
        OutlinedButton(onClick = { preview = ConnectionReports.preview() }) { Text("ดูข้อมูลก่อนส่งออก") }
        OutlinedButton(onClick = { try { export.launch("arena-vpn-reports.json") } catch (_: android.content.ActivityNotFoundException) { ConnectionReports.updateStatus("ไม่พบแอป Files ที่รองรับ กรุณาติดตั้งตัวจัดการเอกสารก่อน") } }) { Text("บันทึกไฟล์ JSON ผ่าน Files") }
        Text("เลือกโฟลเดอร์ในเครื่องได้โดยไม่ต้องมีบริการ Google แล้วแนบไฟล์ในแชตเพื่อให้ช่วยวิเคราะห์เอง")
        TextButton(onClick = { ConnectionReports.clear() }) { Text("ลบรายงานในเครื่อง") }
        Button(enabled = !testing, onClick = {
            if (VpnRepository.connectionState.value !in listOf(ConnectionState.DISCONNECTED, ConnectionState.ERROR)) {
                resultText = "หยุด VPN ของเราก่อน แล้วเปิด VPN แอปอื่น"
            } else {
                testing = true
                scope.launch {
                    try {
                        val result = withContext(Dispatchers.IO) {
                            ConnectionReports.record("external_vpn_probe_started")
                            probe.measure(null, requireNotNull(context.getSystemService(ConnectivityManager::class.java)))
                        }
                        resultText = "VPN ที่มีอยู่: %.2f Mbps • ไม่ทราบบัญชีหรือเส้นทางภายใน".format(result.mbps)
                        ConnectionReports.record(if (result.passed) "external_vpn_probe_passed" else "external_vpn_probe_slow", mbps = result.mbps)
                    } catch (e: CancellationException) { throw e }
                    catch (_: Exception) {
                        resultText = "ไม่มี VPN ที่เข้าถึงได้ หรือปลายทางทดสอบไม่ตอบสนอง"
                        ConnectionReports.record("external_vpn_probe_failed")
                    } finally { testing = false }
                }
            }
        }) { Text(if (testing) "กำลังทดสอบ…" else "ทดสอบ VPN แอปอื่น (ใช้ ≤1 MiB + overhead)") }
        if (testing) TextButton(onClick = { probe.cancel() }) { Text("ยกเลิก") }
        if (resultText.isNotBlank()) Text(resultText)
    }
    if (consent) AlertDialog(onDismissRequest = { consent = false }, title = { Text("อนุญาตบันทึกในเครื่อง?") },
        text = { Text("บันทึกเวลา ผลเชื่อมต่อ ความเร็ว ประเภทอุโมงค์ พอร์ต ping และ fingerprint แบบแฮช ไม่มีการอัปโหลดอัตโนมัติ การส่งออกไฟล์เกิดเมื่อคุณกดเลือกเองเท่านั้น") },
        confirmButton = { TextButton(onClick = { ConnectionReports.setEnabled(true); consent = false }) { Text("อนุญาต") } },
        dismissButton = { TextButton(onClick = { consent = false }) { Text("ยกเลิก") } })
    preview?.let { text -> AlertDialog(onDismissRequest = { preview = null }, title = { Text("ตัวอย่างรายงานล่าสุด") },
        text = { Text(text.take(6000), Modifier.heightIn(max = 400.dp).verticalScroll(rememberScrollState())) },
        confirmButton = { TextButton(onClick = { preview = null }) { Text("ปิด") } }) }
}
