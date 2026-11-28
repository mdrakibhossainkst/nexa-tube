package com.nexa.tube.ui.components

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.nexa.tube.NexaApp
import com.nexa.tube.data.SubscriptionImport
import com.nexa.tube.util.num
import com.nexa.tube.util.tr
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The Takeout .zip itself works too: the subscriptions file is taken from inside it. */
private fun readImportText(bytes: ByteArray): String {
    if (bytes.size > 4 && bytes[0] == 'P'.code.toByte() && bytes[1] == 'K'.code.toByte()) {
        java.util.zip.ZipInputStream(bytes.inputStream()).use { z ->
            var e = z.nextEntry
            var fallback: String? = null
            while (e != null) {
                val n = e.name.lowercase()
                if (!e.isDirectory && (n.endsWith(".csv") || n.endsWith(".json") || n.endsWith(".opml"))) {
                    val t = z.readBytes().toString(Charsets.UTF_8)
                    if (n.contains("subscri")) return t
                    if (fallback == null && Regex("UC[A-Za-z0-9_-]{22}").containsMatchIn(t)) fallback = t
                }
                e = z.nextEntry
            }
            return fallback.orEmpty()
        }
    }
    return bytes.toString(Charsets.UTF_8)
}

/** Remembers a "pick a file → import subscriptions" action. Call the returned lambda to open the dialog. */
@Composable
fun rememberSubscriptionImport(): () -> Unit {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var showHelp by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<String?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val list = withContext(Dispatchers.IO) {
                runCatching { ctx.contentResolver.openInputStream(uri)!!.use { readImportText(it.readBytes()) } }
                    .map { SubscriptionImport.parse(it) }.getOrNull()
            }
            result = when {
                list == null -> tr("ফাইলটি পড়া যায়নি।", "Couldn't read that file.")
                list.isEmpty() -> tr("এই ফাইলে কোনো চ্যানেল পাওয়া যায়নি। Google Takeout-এর subscriptions.csv ফাইলটি বেছে নিন।", "No channels found in this file. Pick the subscriptions.csv file from Google Takeout.")
                else -> {
                    val added = NexaApp.library.importSubscriptions(list)
                    tr("${num(list.size)}টি চ্যানেল পাওয়া গেছে, নতুন যোগ হলো ${num(added)}টি।", "Found ${list.size} channels, added $added new.")
                }
            }
        }
    }
    if (showHelp) AlertDialog(
        onDismissRequest = { showHelp = false },
        title = { Text(tr("YouTube সাবস্ক্রিপশন আনুন", "Import YouTube subscriptions")) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(tr("Google অ্যাকাউন্ট দিয়ে লগইন লাগে না। একবার এভাবে ফাইলটি নিন:", "No Google sign-in needed. Get the file once like this:"), style = MaterialTheme.typography.bodyMedium)
                listOf(
                    tr("১. ব্রাউজারে takeout.google.com খুলুন", "1. Open takeout.google.com in a browser"),
                    tr("২. 'Deselect all' চেপে শুধু 'YouTube and YouTube Music' বেছে নিন", "2. Tap 'Deselect all', then pick only 'YouTube and YouTube Music'"),
                    tr("৩. 'All YouTube data included' থেকে শুধু 'subscriptions' রাখুন", "3. Under 'All YouTube data included' keep only 'subscriptions'"),
                    tr("৪. Export করে ডাউনলোড হওয়া .zip (বা subscriptions.csv) এখানে বেছে নিন", "4. Export, then choose the downloaded .zip (or subscriptions.csv) here"),
                ).forEach { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                Text(tr("NewPipe-এর JSON বা OPML ফাইলও চলবে।", "NewPipe JSON and OPML files work too."), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        confirmButton = { Button(onClick = { showHelp = false; picker.launch(arrayOf("text/*", "application/json", "application/octet-stream", "*/*")) }) { Text(tr("ফাইল বেছে নিন", "Choose file")) } },
        dismissButton = { TextButton(onClick = { showHelp = false }) { Text(tr("বাতিল", "Cancel")) } },
    )
    result?.let { msg ->
        AlertDialog(onDismissRequest = { result = null }, text = { Text(msg) }, confirmButton = { TextButton(onClick = { result = null }) { Text(tr("ঠিক আছে", "OK")) } })
    }
    return { showHelp = true }
}
