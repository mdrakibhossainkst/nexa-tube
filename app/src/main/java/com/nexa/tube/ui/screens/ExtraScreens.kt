package com.nexa.tube.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import com.nexa.tube.NexaApp
import com.nexa.tube.R
import com.nexa.tube.player.PlayerController
import com.nexa.tube.security.AppLock
import com.nexa.tube.ui.components.*
import com.nexa.tube.util.num
import com.nexa.tube.util.tr

@Composable
fun EqualizerScreen(contentPadding: PaddingValues) {
    val s by NexaApp.settings.state.collectAsState()
    val eq = remember { PlayerController.equalizerInfo() }
    Column(Modifier.fillMaxSize()) {
        TopBar(tr("ইকুয়ালাইজার", "Equalizer"), contentPadding)
        if (eq == null) {
            EmptyState(Icons.Rounded.Equalizer, tr("এই ফোনে ইকুয়ালাইজার পাওয়া যায়নি", "Equalizer isn't available on this phone"))
            return@Column
        }
        val bands = eq.numberOfBands.toInt()
        val range = eq.bandLevelRange
        val minL = range[0].toInt(); val maxL = range[1].toInt()
        val levels = remember(s.eqBands, s.eqPreset) {
            mutableStateListOf<Int>().apply { for (i in 0 until bands) add(s.eqBands.getOrNull(i) ?: runCatching { eq.getBandLevel(i.toShort()).toInt() }.getOrDefault(0)) }
        }
        fun save(f: (com.nexa.tube.data.Settings) -> com.nexa.tube.data.Settings) { NexaApp.settings.update(f); PlayerController.applyEqualizer(NexaApp.settings.value) }
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = contentPadding.calculateBottomPadding() + 24.dp)) {
            SettingsGroup(tr("শব্দ", "Sound")) {
                SwitchRow(Icons.Rounded.Equalizer, tr("ইকুয়ালাইজার চালু", "Equalizer on"), null, s.eqEnabled) { v -> save { it.copy(eqEnabled = v) } }
            }
            Text(tr("প্রিসেট", "Presets"), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(start = 20.dp, top = 16.dp, bottom = 6.dp))
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 14.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Pill(tr("নিজের মতো", "Custom"), s.eqPreset < 0, { save { it.copy(eqPreset = -1, eqEnabled = true) } })
                for (p in 0 until eq.numberOfPresets) {
                    val name = runCatching { eq.getPresetName(p.toShort()) }.getOrDefault("Preset $p")
                    Pill(name, s.eqPreset == p, {
                        save { it.copy(eqPreset = p, eqEnabled = true) }
                        val lv = (0 until bands).map { b -> runCatching { eq.getBandLevel(b.toShort()).toInt() }.getOrDefault(0) }
                        NexaApp.settings.update { it.copy(eqBands = lv) }
                    })
                }
            }
            GlassCard(Modifier.padding(14.dp).fillMaxWidth()) {
                Row(Modifier.fillMaxWidth().height(240.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
                    for (b in 0 until bands) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.weight(1f)) {
                            Text(num((levels[b] / 100).toString()) + "dB", style = MaterialTheme.typography.labelSmall)
                            Slider(
                                value = levels[b].toFloat(), valueRange = minL.toFloat()..maxL.toFloat(),
                                onValueChange = { levels[b] = it.toInt() },
                                onValueChangeFinished = { save { st -> st.copy(eqPreset = -1, eqEnabled = true, eqBands = levels.toList()) } },
                                modifier = Modifier.weight(1f).vertical(),
                            )
                            val hz = runCatching { eq.getCenterFreq(b.toShort()) / 1000 }.getOrDefault(0)
                            Text(if (hz >= 1000) num((hz / 1000).toString()) + "k" else num(hz.toString()), style = MaterialTheme.typography.labelSmall, textAlign = TextAlign.Center)
                        }
                    }
                }
            }
            SettingsGroup(tr("বেস বুস্ট", "Bass boost")) {
                Slider(value = s.bassBoost.toFloat(), valueRange = 0f..1000f, onValueChange = { v -> NexaApp.settings.update { it.copy(bassBoost = v.toInt()) } },
                    onValueChangeFinished = { save { it.copy(eqEnabled = true) } }, modifier = Modifier.padding(horizontal = 16.dp))
            }
        }
    }
}

/** Rotates a horizontal Slider into a vertical one (same layout trick used widely in Compose). */
private fun Modifier.vertical() = this
    .graphicsLayer { rotationZ = 270f; transformOrigin = TransformOrigin(0f, 0f) }
    .layout { measurable, constraints ->
        val placeable = measurable.measure(Constraints(minWidth = constraints.minHeight, maxWidth = constraints.maxHeight, minHeight = constraints.minWidth, maxHeight = constraints.maxWidth))
        layout(placeable.height, placeable.width) { placeable.place(-placeable.width, 0) }
    }

/** Full-screen lock: biometric prompt first (if enabled), PIN always works. */
@Composable
fun LockScreen(activity: FragmentActivity, onUnlock: () -> Unit) {
    val s = NexaApp.settings.value
    var pin by remember { mutableStateOf("") }
    var wrong by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { if (s.biometric) AppLock.promptBiometric(activity, onUnlock) }
    GlassBackground {
        Column(Modifier.fillMaxSize().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            androidx.compose.foundation.Image(painterResource(R.drawable.nexatube_mark), null, Modifier.size(96.dp))
            Spacer(Modifier.height(18.dp))
            Text(tr("NexaTube লক করা আছে", "NexaTube is locked"), style = MaterialTheme.typography.titleLarge)
            Spacer(Modifier.height(18.dp))
            OutlinedTextField(pin, { pin = it.filter(Char::isDigit).take(8); wrong = false; if (pin.length >= 4 && AppLock.check(pin, s.pinHash)) onUnlock() },
                label = { Text("PIN") }, isError = wrong, singleLine = true,
                visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword))
            if (wrong) Text(tr("PIN ঠিক হয়নি", "Wrong PIN"), color = MaterialTheme.colorScheme.error)
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(onClick = { if (AppLock.check(pin, s.pinHash)) onUnlock() else wrong = true }) { Text(tr("খুলুন", "Unlock")) }
                if (s.biometric && AppLock.biometricAvailable(activity)) OutlinedButton(onClick = { AppLock.promptBiometric(activity, onUnlock) }) {
                    Icon(Icons.Rounded.Fingerprint, null); Spacer(Modifier.width(6.dp)); Text(tr("আঙুলের ছাপ", "Fingerprint"))
                }
            }
        }
    }
}

/** Shown when kids mode's daily limit is used up. Parent PIN can add more time. */
@Composable
fun KidsLimitDialog() {
    val hit by PlayerController.kidsLimitHit.collectAsState()
    if (!hit) return
    var askPin by remember { mutableStateOf(false) }
    if (askPin) {
        VerifyPinDialog(tr("অভিভাবকের PIN দিন (আরও ৩০ মিনিট)", "Parent PIN (30 more minutes)"), NexaApp.settings.value.kidsPinHash, {
            NexaApp.settings.addKidsUsage(-30 * 60_000L); PlayerController.dismissKidsLimit()
        }, { askPin = false })
        return
    }
    AlertDialog(
        onDismissRequest = { PlayerController.dismissKidsLimit() },
        icon = { Icon(Icons.Rounded.Bedtime, null) },
        title = { Text(tr("আজকের সময় শেষ", "Time's up for today")) },
        text = { Text(tr("আজকের জন্য দেখার সময় শেষ হয়েছে। কাল আবার দেখা যাবে!", "Today's watching time is over. See you tomorrow!")) },
        confirmButton = { TextButton(onClick = { PlayerController.dismissKidsLimit() }) { Text(tr("ঠিক আছে", "OK")) } },
        dismissButton = { TextButton(onClick = { askPin = true }) { Text(tr("অভিভাবক", "Parent")) } },
    )
}
