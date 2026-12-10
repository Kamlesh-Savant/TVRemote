package com.tvremote.app

import android.content.Context

class Prefs(context: Context) {
    private val p = context.applicationContext.getSharedPreferences("tvremote", Context.MODE_PRIVATE)

    var lastHost: String?
        get() = p.getString("last_host", null)
        set(v) = p.edit().putString("last_host", v).apply()

    var lastName: String?
        get() = p.getString("last_name", null)
        set(v) = p.edit().putString("last_name", v).apply()

    /** Speech recognition language for the mic button: "en-IN" or "hi-IN". */
    var voiceLang: String
        get() = p.getString("voice_lang", "en-IN") ?: "en-IN"
        set(v) = p.edit().putString("voice_lang", v).apply()

    fun isPaired(host: String): Boolean = p.getStringSet("paired", null)?.contains(host) == true

    fun setPaired(host: String, paired: Boolean) {
        val set = HashSet(p.getStringSet("paired", null) ?: emptySet())
        if (paired) set.add(host) else set.remove(host)
        p.edit().putStringSet("paired", set).apply()
    }
}
