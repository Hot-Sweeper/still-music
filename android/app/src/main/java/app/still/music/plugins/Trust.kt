package app.still.music.plugins

/**
 * Whether a plugin on this phone may be used (still-ecosystem/plugins/SPEC.md,
 * Android runtime, Trust). Plain Kotlin, no Android, so the rules are tested
 * on the computer (TrustTest).
 *
 * Nothing is trusted because it is installed. A plugin is used only after the
 * person saw its name, author, what it may do and its signing certificate's
 * fingerprint and said Add. That fingerprint is pinned with what it could do
 * then; another signer, or more than it could do then, shows the sheet again
 * before it is used. An APK that asks Android for more than its manifest says
 * is refused outright.
 */
object Trust {
    const val INTERNET = "android.permission.INTERNET"
    const val NETWORK_STATE = "android.permission.ACCESS_NETWORK_STATE"

    /** What was agreed to when the person said Add. */
    data class Pin(val cert: String, val hosts: Set<String>, val permissions: Set<String>, val version: String)

    /** What the installed APK is now. */
    data class Seen(
        val pkg: String,
        val cert: String,
        /** Android permissions the APK asks for. */
        val permissions: Set<String>,
        /** permissions.network of its manifest. */
        val hosts: Set<String>,
        val version: String,
    )

    sealed class Verdict {
        /** Never added: the sheet first. */
        data object New : Verdict()
        /** Added, same signer, nothing more than agreed. */
        data object Trusted : Verdict()
        /** Added before, but signed by someone else now or able to do more: the sheet again, showing what changed. */
        data class Review(val otherSigner: Boolean, val newHosts: Set<String>, val newPermissions: Set<String>) : Verdict()
        /** Asks Android for more than its manifest says: never used. */
        data class Refused(val extra: Set<String>) : Verdict()
    }

    /**
     * The Android permissions an APK asks for beyond what its manifest allows:
     * INTERNET (and the harmless network state) only when it declares hosts;
     * permissions the package defines for itself (AndroidX adds one) are its own business.
     */
    fun excess(seen: Seen): Set<String> {
        val allowed = if (seen.hosts.isNotEmpty()) setOf(INTERNET, NETWORK_STATE) else emptySet()
        return seen.permissions.filterTo(sortedSetOf()) { p -> p !in allowed && !p.startsWith(seen.pkg + ".") }
    }

    fun judge(pin: Pin?, seen: Seen): Verdict {
        val extra = excess(seen)
        if (extra.isNotEmpty()) return Verdict.Refused(extra)
        if (pin == null) return Verdict.New
        val otherSigner = !pin.cert.equals(seen.cert, ignoreCase = true)
        val newHosts = seen.hosts - pin.hosts
        val newPermissions = seen.permissions - pin.permissions
        return if (otherSigner || newHosts.isNotEmpty() || newPermissions.isNotEmpty()) Verdict.Review(otherSigner, newHosts, newPermissions) else Verdict.Trusted
    }

    /** What Add pins. */
    fun pinOf(seen: Seen) = Pin(seen.cert.uppercase(), seen.hosts, seen.permissions, seen.version)

    /** SHA-256 of a certificate as people compare it: AB:CD:… (like apksigner and keytool). */
    fun fingerprint(certBytes: ByteArray): String =
        java.security.MessageDigest.getInstance("SHA-256").digest(certBytes).joinToString(":") { "%02X".format(it) }
}

/** The contract this app speaks with plugin APKs (AIDL app.still.plugin.IStillPlugin). */
object Contract {
    const val VERSION = 1
    const val ACTION = "app.still.plugin.MUSIC_SOURCE"
    const val MANIFEST = "app.still.plugin.manifest"
    /** Methods a music source answers, with how long the app waits for each (the home runtime's timeouts). */
    val timeouts = mapOf(
        "search" to 20_000L, "album" to 25_000L, "artist" to 25_000L, "faces" to 30_000L,
        "stream" to 150_000L, "warm" to 5_000L, "save" to 15 * 60_000L, "lyrics" to 20_000L, "match" to 60_000L,
        // The account from home (Accounts.kt): a plugin may ask its service whether it is Premium.
        "settings" to 30_000L,
    )
}
