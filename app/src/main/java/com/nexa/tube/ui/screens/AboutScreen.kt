package com.nexa.tube.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nexa.tube.BuildConfig
import com.nexa.tube.R
import com.nexa.tube.ui.components.*
import com.nexa.tube.util.num
import com.nexa.tube.util.tr

const val WEBSITE_URL = "https://nexatube.pages.dev/"
const val WEBSITE_LABEL = "nexatube.pages.dev"
const val ISSUES_URL = "https://github.com/mdrakibhossainkst/nexa-tube/issues"
const val DEVELOPER_NAME = "Md. Rakib Hossain"

data class DonateMethod(val name: String, val number: String, val color: Color, val logo: Int)

val DONATE_METHODS = listOf(
    DonateMethod("bKash", "01920363264", Color(0xFFE2136E), R.drawable.donate_bkash),
    DonateMethod("Nagad", "01920363264", Color(0xFFEC1C24), R.drawable.donate_nagad),
    DonateMethod("Rocket", "016192685013", Color(0xFF8C3494), R.drawable.donate_rocket),
)

/** 01920363264 -> 01920-363264 ; 016192685013 -> 0161-9268-5013 (display only). */
fun groupNumber(d: String): String = when (d.length) {
    11 -> d.substring(0, 5) + "-" + d.substring(5)
    12 -> d.substring(0, 4) + "-" + d.substring(4, 8) + "-" + d.substring(8)
    else -> d
}

fun openUrl(ctx: Context, url: String) { runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } }

fun copyText(ctx: Context, label: String, text: String) {
    (ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText(label, text))
}

/** Round developer photo, shown as-is (object-fit contain, no crop, no extra ring) — same as Nexa TG Drive. */
@Composable
fun DeveloperCredit(size: Int = 120) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Image(painterResource(R.drawable.developer_photo), DEVELOPER_NAME, Modifier.size(size.dp).shadow(14.dp, CircleShape, clip = false), contentScale = ContentScale.Fit)
        Spacer(Modifier.height(12.dp))
        Text(tr("ডেভেলপার", "DEVELOPER"), fontSize = 11.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 1.2.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(DEVELOPER_NAME, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 2.dp))
    }
}

@Composable
fun AboutScreen(contentPadding: PaddingValues) {
    val ctx = LocalContext.current
    var support by remember { mutableStateOf(false) }
    var copied by remember { mutableStateOf(false) }
    var licence by remember { mutableStateOf<String?>(null) }
    Column(Modifier.fillMaxSize()) {
        TopBar(tr("অ্যাপ সম্পর্কে", "About"), contentPadding)
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = contentPadding.calculateBottomPadding() + 24.dp)) {
            // hero: logo + name + slogan + version/website/support, divider, developer credit
            GlassCard(Modifier.padding(14.dp).fillMaxWidth(), corner = 26.dp, padding = PaddingValues(vertical = 26.dp, horizontal = 18.dp)) {
                Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                    Image(painterResource(R.drawable.nexatube_logo), tr("NexaTube লোগো", "NexaTube logo"), Modifier.height(110.dp), contentScale = ContentScale.Fit)
                    Spacer(Modifier.height(10.dp))
                    Text(tr("বিজ্ঞাপন ছাড়া ইউটিউব ও ইউটিউব মিউজিক", "YouTube and YouTube Music without ads"), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
                    Spacer(Modifier.height(12.dp))
                    // Version · Website · Support on ONE row, every label single-line.
                    val chip = Modifier.clip(CircleShape)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally), verticalAlignment = Alignment.CenterVertically) {
                        Text("v" + num(BuildConfig.VERSION_NAME), fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false,
                            modifier = chip.border(1.dp, MaterialTheme.colorScheme.outlineVariant, CircleShape).padding(horizontal = 10.dp, vertical = 6.dp))
                        Row(chip.border(1.dp, MaterialTheme.colorScheme.outlineVariant, CircleShape).clickable { openUrl(ctx, WEBSITE_URL) }.padding(horizontal = 10.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(tr("ওয়েবসাইট", "Website"), fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false)
                            Spacer(Modifier.width(4.dp)); Icon(Icons.Rounded.OpenInNew, null, Modifier.size(13.dp), tint = MaterialTheme.colorScheme.primary)
                        }
                        val pink = if (com.nexa.tube.ui.theme.LocalGlass.current.isDark) Color(0xFFFF7A9C) else Color(0xFFC2185B)
                        Row(chip.background(pink.copy(alpha = 0.12f)).border(1.dp, pink.copy(alpha = 0.35f), CircleShape).clickable { support = true }.padding(horizontal = 10.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Rounded.Favorite, null, Modifier.size(13.dp), tint = pink); Spacer(Modifier.width(4.dp))
                            Text(tr("সহায়তা", "Support"), fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = pink, maxLines = 1, softWrap = false)
                        }
                    }
                    HorizontalDivider(Modifier.padding(vertical = 22.dp))
                    DeveloperCredit(120)
                }
            }
            SettingsGroup(tr("লিংক", "Links")) {
                SettingRow(Icons.Rounded.Language, tr("ওয়েবসাইট", "Website"), WEBSITE_LABEL, onClick = { openUrl(ctx, WEBSITE_URL) }) { Icon(Icons.Rounded.OpenInNew, null, Modifier.size(18.dp)) }
                SettingRow(Icons.Rounded.Favorite, tr("ডেভেলপারকে সহায়তা করুন", "Support the developer"), tr("বিকাশ · নগদ · রকেট", "bKash · Nagad · Rocket"), onClick = { support = true })
                SettingRow(Icons.Rounded.BugReport, tr("সমস্যা জানান", "Report an issue"), tr("কী ভুল হয়েছে আমাদের জানান", "Tell us what went wrong"), onClick = { openUrl(ctx, ISSUES_URL) }) { Icon(Icons.Rounded.OpenInNew, null, Modifier.size(18.dp)) }
            }
            SettingsGroup(tr("ওপেন-সোর্স লাইসেন্স", "Open-source licences")) {
                SettingRow(Icons.Rounded.Gavel, tr("MP3 এনকোডার (jump3r · LAME)", "MP3 encoder (jump3r · LAME)"), "GNU LGPL 2.1", onClick = { licence = "lgpl" })
                SettingRow(Icons.Rounded.Description, tr("অন্যান্য লাইব্রেরি", "Other libraries"), "Apache 2.0", onClick = { licence = "apache" })
            }
            SettingsGroup(tr("ডায়াগনস্টিক", "Diagnostics")) {
                SettingRow(if (copied) Icons.Rounded.Check else Icons.Rounded.ContentCopy, tr("ডায়াগনস্টিক কপি করুন", "Copy diagnostics"), tr("অ্যাপ ভার্সন ও ফোনের তথ্য", "App version and phone info"), onClick = {
                    val s = com.nexa.tube.NexaApp.settings.value
                    val text = listOf(
                        "NexaTube ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
                        "Android ${android.os.Build.VERSION.RELEASE} (SDK ${android.os.Build.VERSION.SDK_INT}) · ${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}",
                        "Language: ${s.language} · Theme: ${s.themeMode}/${s.palette} · Quality ${s.quality}p · Mobile ${s.dataSaverQuality}",
                    ).joinToString("\n")
                    copyText(ctx, "NexaTube diagnostics", text); copied = true
                })
            }
            Text(tr("NexaTube কোনো অ্যাকাউন্ট চায় না, বিজ্ঞাপন দেখায় না, আপনার ইতিহাস কোথাও পাঠায় না। এটি Google বা YouTube-এর তৈরি বা অনুমোদিত নয়।",
                "NexaTube needs no account, shows no ads and never uploads your history. It is not made or endorsed by Google or YouTube."),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(24.dp))
        }
    }
    if (support) SupportSheet { support = false }
    licence?.let { LicenceSheet(it) { licence = null } }
}

/**
 * Licence notices. The MP3 encoder (jump3r, a Java port of LAME) is LGPL 2.1: its notice, the
 * full licence text and where to get its source are shown here, as the licence asks.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LicenceSheet(which: String, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val lgplText = remember { runCatching { ctx.assets.open("licenses/LGPL-2.1.txt").bufferedReader().use { it.readText() } }.getOrDefault("") }
    ModalBottomSheet(onDismissRequest = onClose) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 32.dp)) {
            if (which == "lgpl") {
                Text("jump3r 1.0.5 — MP3 encoder", style = MaterialTheme.typography.titleMedium)
                Text(tr("NexaTube \"MP3 হিসেবে ডাউনলোড\" করার সময় এই এনকোডার ব্যবহার করে। এটি LAME (lame.sourceforge.io)-এর জাভা পোর্ট, GNU Lesser General Public License 2.1-এর অধীনে। লাইব্রেরিটি পরিবর্তন ছাড়াই আলাদা মডিউল হিসেবে যুক্ত; এর সোর্স কোড পাওয়া যাবে:",
                    "NexaTube uses this encoder for \"Download as MP3\". It is a Java port of LAME (lame.sourceforge.io), licensed under the GNU Lesser General Public License 2.1. The library is included unmodified as a separate module; its source code is available at:"),
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp))
                Text("github.com/Sciss/jump3r", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(vertical = 6.dp).clickable { openUrl(ctx, "https://github.com/Sciss/jump3r") })
                Text("© The LAME project contributors · jump3r port by Hanns Holger Rutz (Sciss)", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                HorizontalDivider(Modifier.padding(vertical = 14.dp))
                Text(lgplText, style = MaterialTheme.typography.bodySmall.copy(fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace, fontSize = 10.sp), color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                Text(tr("অন্যান্য ওপেন-সোর্স লাইব্রেরি", "Other open-source libraries"), style = MaterialTheme.typography.titleMedium)
                Text(tr("নিচের সবগুলো Apache License 2.0-এর অধীনে:", "All of the following are licensed under the Apache License 2.0:"),
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(vertical = 6.dp))
                listOf("AndroidX (Compose, Media3 / ExoPlayer, Core, Activity, Lifecycle, Biometric) — Google", "Coil — Coil Contributors", "OkHttp — Square, Inc.",
                    "Kotlin & kotlinx.coroutines — JetBrains", "Haze (glass blur) — Chris Banes").forEach {
                    Text("•  $it", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(vertical = 3.dp))
                }
                Text("apache.org/licenses/LICENSE-2.0", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(top = 10.dp).clickable { openUrl(ctx, "https://www.apache.org/licenses/LICENSE-2.0") })
                Text(tr("ফন্ট (SIL Open Font License 1.1):", "Fonts (SIL Open Font License 1.1):"), style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 14.dp, bottom = 4.dp))
                listOf("Outfit — The Outfit Project Authors", "Noto Sans Bengali — The Noto Project Authors (Google)").forEach {
                    Text("•  $it", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(vertical = 3.dp))
                }
                Text("openfontlicense.org", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(top = 6.dp).clickable { openUrl(ctx, "https://openfontlicense.org") })
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SupportSheet(onClose: () -> Unit) {
    val ctx = LocalContext.current
    ModalBottomSheet(onDismissRequest = onClose) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 28.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            val pink = if (com.nexa.tube.ui.theme.LocalGlass.current.isDark) Color(0xFFFF7A9C) else Color(0xFFC2185B)
            Box(Modifier.size(56.dp).clip(CircleShape).background(pink.copy(alpha = 0.14f)), contentAlignment = Alignment.Center) { Icon(Icons.Rounded.Favorite, null, tint = pink, modifier = Modifier.size(26.dp)) }
            Text(tr("NexaTube ভালো লাগছে?", "Enjoying NexaTube?"), style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(top = 10.dp))
            Text(tr("NexaTube সম্পূর্ণ ফ্রি, কোনো বিজ্ঞাপন নেই। এটি আপনার কাজে এলে যেকোনো পরিমাণ দিয়ে $DEVELOPER_NAME-এর কাজে সহায়তা করতে পারেন — এতে নতুন আপডেট আসতে থাকবে।",
                "NexaTube is free, with no ads. If it helps you, you can support $DEVELOPER_NAME's work with any amount you like — it keeps the updates coming."),
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center, modifier = Modifier.padding(vertical = 8.dp))
            DONATE_METHODS.forEach { m ->
                var done by remember { mutableStateOf(false) }
                Row(Modifier.padding(vertical = 6.dp).fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(m.color.copy(alpha = 0.07f)).border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(18.dp)).padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.width(84.dp).height(48.dp).clip(RoundedCornerShape(14.dp)).background(Color.White).padding(6.dp), contentAlignment = Alignment.Center) {
                        Image(painterResource(m.logo), m.name, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize())
                    }
                    Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                        Text(m.name + "  ·  " + tr("পার্সোনাল · সেন্ড মানি", "Personal · Send Money"), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, fontWeight = FontWeight.Medium)
                        Text(groupNumber(m.number), color = MaterialTheme.colorScheme.onSurface, fontSize = 19.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.6.sp)
                    }
                    FilledTonalButton(onClick = { copyText(ctx, m.name, m.number); done = true; com.nexa.tube.ui.Nav.toast(tr("${m.name} নম্বর কপি হয়েছে", "${m.name} number copied")) }) {
                        Icon(if (done) Icons.Rounded.Check else Icons.Rounded.ContentCopy, null, Modifier.size(16.dp)); Spacer(Modifier.width(4.dp))
                        Text(if (done) tr("কপি হয়েছে", "Copied") else tr("কপি", "Copy"))
                    }
                }
            }
            Text(tr("আপনার বিকাশ, নগদ বা রকেট অ্যাপ খুলুন, সেন্ড মানি বেছে নিন এবং নম্বরটি পেস্ট করুন। যেকোনো পরিমাণই স্বাগত।", "Open your bKash, Nagad or Rocket app, choose Send Money and paste the number. Any amount is welcome."),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 8.dp))
            Text(tr("সহায়তা করা সম্পূর্ণ ঐচ্ছিক। Nexa থেকে কেউ কখনো আপনার পিন, ওটিপি বা পাসওয়ার্ড চাইবে না।", "Supporting is completely optional. Nobody from Nexa will ever ask for your PIN, OTP or password."),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 6.dp))
        }
    }
}
