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

fun sbCategoryName(cat: String): String = when (cat) {
    "sponsor" -> tr("স্পনসর", "Sponsor")
    "selfpromo" -> tr("নিজের প্রচার", "Self-promotion")
    "interaction" -> tr("লাইক/সাবস্ক্রাইব অনুরোধ", "Interaction reminder")
    "intro" -> tr("শুরুর অংশ", "Intro")
    "outro" -> tr("শেষের অংশ", "Outro")
    "preview" -> tr("প্রিভিউ/রিক্যাপ", "Preview / recap")
    "music_offtopic" -> tr("গানের বাইরের অংশ", "Non-music section")
    "filler" -> tr("অপ্রয়োজনীয় অংশ", "Filler")
    else -> cat
}
