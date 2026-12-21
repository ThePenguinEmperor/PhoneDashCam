package com.penguin.dashcam.link

import android.content.Context

/**
 * The one PC this phone may talk to.
 * @property hosts Addresses to try in order: home network first, then Tailscale.
 * @property secret 16 bytes known only to the phone and the PC.
 */
class Pairing(val port: Int, val hosts: List<String>, val secret: ByteArray) {

    /** Writes the pairing as the text that the PC shows as a QR code. */
    fun toText(): String {
        val key = secret.joinToString("") { "%02x".format(it) }
        return listOf(MARK, port.toString(), hosts.joinToString(","), key).joinToString("|")
    }

    companion object {
        private const val MARK = "DASHCAM1"
        private const val PREFS = "link"
        private const val KEY = "pairing"
        private const val MOST_HOSTS = 8

        // region text
        /** Reads the text of a pairing code, or returns null for anything else. */
        fun parse(text: String): Pairing? {
            val fields = text.trim().split("|")
            if (fields.size != 4 || fields[0].uppercase() != MARK) return null
            val port = fields[1].toIntOrNull()
            val hosts = usable(fields[2].split(","))
            val isKey = fields[3].matches(Regex("[0-9a-fA-F]{32}"))
            if (port == null || port !in 1..65535 || hosts.isEmpty() || !isKey) return null
            return Pairing(port, hosts, fields[3].chunked(2).map { it.toInt(16).toByte() }.toByteArray())
        }

        /** Keeps only home network, Tailscale and this-device addresses, so nothing can point the app at the internet. */
        fun usable(hosts: List<String>): List<String> {
            return hosts.map { it.trim() }.filter { isLocal(it) }.distinct().take(MOST_HOSTS)
        }

        private fun isLocal(host: String): Boolean {
            val parts = host.split(".").map { it.toIntOrNull() ?: return false }
            if (parts.size != 4 || parts.any { it !in 0..255 }) return false
            return when (parts[0]) {
                10, 127 -> true
                172 -> parts[1] in 16..31
                192 -> parts[1] == 168
                100 -> parts[1] in 64..127
                else -> false
            }
        }
        // endregion text

        // region storage
        /** Returns the saved pairing, or null when no PC is paired. */
        fun load(context: Context): Pairing? {
            val text = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, null)
            return if (text == null) null else parse(text)
        }

        /** Saves a pairing, or forgets the PC when null. */
        fun save(context: Context, pairing: Pairing?) {
            val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            prefs.edit().putString(KEY, pairing?.toText()).apply()
        }
        // endregion storage
    }
}
