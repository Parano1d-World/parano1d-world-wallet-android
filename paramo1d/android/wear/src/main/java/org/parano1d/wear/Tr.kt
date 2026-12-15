package org.parano1d.wear

import android.content.Context

/**
 * Languages (Dec 2026, to match iOS): the watch follows its own language setting. English, Spanish, Simplified and
 * Traditional Chinese; anything else stays English. The tables in assets/i18n are the phone app's, cut down to the
 * text the watch shows. Names, amounts, addresses and message text pass through unchanged.
 */
object Tr {
    @Volatile private var app: Context? = null
    @Volatile private var table = I18nTable("en", null)

    fun init(context: Context) { if (app == null) app = context.applicationContext }

    fun t(text: String): String {
        val context = app ?: return text
        val lang = I18nTable.pick(context.resources.configuration.locales.get(0))
        var now = table
        if (now.lang != lang) synchronized(this) {
            now = table
            if (now.lang != lang) {
                val json = if (lang == "en") null else runCatching { context.assets.open("i18n/$lang.json").use { it.readBytes().toString(Charsets.UTF_8) } }.getOrNull()
                now = I18nTable(if (json == null) "en" else lang, json)
                table = now
            }
        }
        return now.t(text)
    }
}

fun tr(text: String): String = Tr.t(text)
