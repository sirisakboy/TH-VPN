package com.arenavpn.android.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.arenavpn.android.data.*

@Composable
fun CarrierPairingCard() {
    val enabled by VpnRepository.carrierPairingEnabled.collectAsState()
    val sim by VpnRepository.pairingSim.collectAsState()
    val tweak by VpnRepository.selectedTweak.collectAsState()
    var consent by remember { mutableStateOf(false) }
    var showHosts by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().padding(vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("จับคู่โปรซิม × Host/SNI × เซิร์ฟเวอร์/พอร์ต", style = MaterialTheme.typography.titleMedium)
        Row {
            Checkbox(checked = enabled, onCheckedChange = { if (it) consent = true else VpnRepository.setCarrierPairingEnabled(false) })
            Text("ลองจับคู่จริง เกณฑ์มากกว่า 1 Mbps", Modifier.padding(top = 12.dp))
        }
        Text("โปรที่เลือก: ${tweak.name}")
        Text(if (CarrierHostCatalog.hosts(tweak.id).isEmpty()) "โปรนี้ใช้สแกนเส้นทางชื่อเดียวกันตามเดิม; จับคู่ Host รองรับ TrueID, NoPro, 64 Kbps, WhatsApp และ Twitter" else
            "รองรับโปรนี้ • สูงสุด ${CarrierPairing.MAX_ATTEMPTS} คู่/ครั้ง ไม่ใช่ครบทุกคู่ • พอร์ต/บัญชีจากไฟล์เท่านั้น")
        Text("ป้าย SIM สำหรับจำคู่ที่ผ่าน (เลือกด้วยตนเอง ไม่อ่านเบอร์/IMSI และไม่สลับซิมให้)")
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf("slot-1" to "SIM 1", "slot-2" to "SIM 2", "esim" to "eSIM").forEach { (id, label) ->
                FilterChip(selected = sim == id, onClick = { VpnRepository.setPairingSim(id) }, label = { Text(label) })
            }
        }
        Text("เลือกซิมดาต้าจริงใน Android ให้ตรงกับป้ายนี้ แล้วปิด Wi-Fi ก่อนกดเชื่อมต่อ เปลี่ยนโปรเมื่อไรให้เลือกโปรในแอปใหม่ คู่ที่จำไว้จะทดสอบความเร็วซ้ำทุกครั้ง")
        TextButton(onClick = { showHosts = !showHosts }) { Text(if (showHosts) "ซ่อน Host ตามภาพ" else "ดู Host ตามภาพแบบตรงตัว (${CarrierHostCatalog.trueIdScreenshotHosts.size} รายการ)") }
        if (showHosts) Text(CarrierHostCatalog.trueIdScreenshotHosts.joinToString("\n"))
        Text("www.trueid.net ≠ trueid.net • ภาพเป็นรายการลิงก์ ไม่ใช่หลักฐานสิทธิ์โปร/เน็ตฟรี • บัญชี VPN ต้องไม่หมดอายุ")
    }
    if (consent) AlertDialog(onDismissRequest = { consent = false }, title = { Text("เปิดการทดลองจับคู่?") },
        text = { Text("ลองเซิร์ฟเวอร์ที่มีบัญชีในแอปสูงสุด 8 ตัว กับ Host แบบตรงตัว ไม่เกิน 64 คู่/ครั้ง ดาวน์โหลดทดสอบสูงสุด 64 MiB รวมทั้งมี overhead เพิ่มเติม อาจมีค่าดาต้า ใช้ดาต้าซิมเท่านั้น ไม่รับรองเน็ตฟรีหรือเพิ่มความเร็วเหนือแพ็กเกจ กดตัดการเชื่อมต่อเพื่อยกเลิก การปิดตัวเลือกนี้มีผลในการเชื่อมต่อครั้งถัดไป") },
        confirmButton = { TextButton(onClick = { VpnRepository.setCarrierPairingEnabled(true); consent = false }) { Text("เข้าใจและเปิด") } },
        dismissButton = { TextButton(onClick = { consent = false }) { Text("ยกเลิก") } })
}
