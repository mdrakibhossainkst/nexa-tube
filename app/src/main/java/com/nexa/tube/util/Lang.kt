package com.nexa.tube.util

import com.nexa.tube.NexaApp

/**
 * App text in two languages. English is the default; Bengali is one switch away
 * in Settings. The UI tree is keyed on the language, so switching re-renders
 * every screen at once without restarting the app.
 */
fun tr(bn: String, en: String): String = if (isBangla()) bn else en

fun isBangla(): Boolean = runCatching { NexaApp.settings.value.language == "bn" }.getOrDefault(false)

private val bnDigits = charArrayOf('০', '১', '২', '৩', '৪', '৫', '৬', '৭', '৮', '৯')

/** Bengali digits when the UI is in Bengali. */
fun num(s: String): String = if (!isBangla()) s else buildString { s.forEach { c -> append(if (c in '0'..'9') bnDigits[c - '0'] else c) } }
fun num(n: Number): String = num(n.toString())

