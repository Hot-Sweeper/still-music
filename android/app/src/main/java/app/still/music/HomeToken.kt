package app.still.music

import android.content.SharedPreferences
import android.util.Base64

/**
 * The device token at rest. It opens the whole library at home, so it is kept sealed with a key in
 * Android's Keystore ([Accounts.Sealer], the way the accounts from home are kept), never as plain text
 * in the app's prefs. Up to 0.9.25 it was kept plain: the first read seals it and drops the plain copy,
 * so an update keeps its pairing. A phone whose Keystore says no keeps it plain as before (pairing
 * matters more than the seal); one whose sealed copy cannot be opened any more has no token, and the
 * app pairs again by itself (Sync.autoConnect) with its library, settings and songs untouched.
 */
object HomeToken {
    private const val ALIAS = "still-music-home"

    /** Tests stand in for the Keystore (Robolectric has none). */
    @Volatile internal var sealer: Accounts.Sealer = Accounts.Sealer { Accounts.keystoreKey(ALIAS) }

    private fun sealedKey(plain: String) = "$plain-sealed"

    /** The token kept under [key] in [prefs]: the sealed copy, else a plain one (0.9.25, or no Keystore). Seals a plain one it finds. */
    fun read(prefs: SharedPreferences, key: String): String? {
        prefs.getString(sealedKey(key), null)?.let { sealed ->
            runCatching { String(sealer.open(Base64.decode(sealed, Base64.NO_WRAP)), Charsets.UTF_8) }.getOrNull()?.let { return it }
        }
        val plain = prefs.getString(key, null) ?: return null
        prefs.edit().also { write(it, key, plain) }.apply()
        return plain
    }

    /** Keeps [token] (null forgets it) under [key]: sealed when the Keystore works, else plain as before. */
    fun write(edit: SharedPreferences.Editor, key: String, token: String?) {
        if (token == null) { edit.remove(key).remove(sealedKey(key)); return }
        val sealed = runCatching {
            val box = sealer.seal(token.toByteArray(Charsets.UTF_8))
            // Only a seal that opens again replaces the plain copy.
            check(String(sealer.open(box), Charsets.UTF_8) == token)
            Base64.encodeToString(box, Base64.NO_WRAP)
        }.getOrNull()
        if (sealed != null) edit.putString(sealedKey(key), sealed).remove(key)
        else edit.putString(key, token).remove(sealedKey(key))
    }
}
