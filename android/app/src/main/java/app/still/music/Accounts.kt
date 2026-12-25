package app.still.music

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.still.music.plugins.PhonePlugin
import app.still.music.plugins.PluginHost
import org.json.JSONObject
import java.io.File
import java.security.KeyStore
import java.security.MessageDigest
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * A source's account carried from the home to this phone (still-ecosystem
 * plugins/SPEC.md, Accounts): the sign-in the desktop shared from the
 * Still browser, so a source on the phone plays its better sound and songs
 * that need an account.
 *
 * The home names its accounts in /api/library (`accounts: { id: { rev,
 * prefix } }`). A new or changed one is fetched (`GET /api/plugins/:id/
 * account`, the same token as every call), kept sealed with a key in Android's
 * Keystore (never readable as a file), and handed to each added phone plugin
 * that says `"account": true` and is the same source (its id, else its
 * prefix), through its `settings` method. One the home no longer has, or every
 * one when this phone leaves its home, is forgotten here and the plugins hear
 * `{"cookies": null}`.
 *
 * A copy goes stale when the service rotates the session it came from. When a
 * plugin says `"account": false` while the home has one, or a call fails with
 * `needs-account`, the account is fetched from the home again at once (at most
 * once per five minutes per account) and handed over again ([stale]). The
 * plugins are asked how they stand (`settings {}`) when the app comes to the
 * front and before a keep ([recheck]). When the home's own copy is signed out
 * too (its `state` in /api/library), or a fresh copy is refused as well,
 * [needsSignIn] says so: one quiet line in Settings, never a popup.
 */
object Accounts {
    /** What a plugin said it does with the account: signed in, and whether that account is Premium (null: it cannot tell). */
    data class Using(val name: String, val account: Boolean, val premium: Boolean?)

    /** Seals and opens what is kept on the phone: AES-GCM, `[iv length][iv][sealed]`. */
    class Sealer(private val key: () -> SecretKey) {
        fun seal(plain: ByteArray): ByteArray {
            val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key()) }
            val iv = c.iv
            return byteArrayOf(iv.size.toByte()) + iv + c.doFinal(plain)
        }
        fun open(sealed: ByteArray): ByteArray {
            val n = sealed[0].toInt()
            val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, sealed, 1, n)) }
            return c.doFinal(sealed, 1 + n, sealed.size - 1 - n)
        }
    }

    /** The key lives in Android's Keystore (in the phone's secure hardware when it has it) and never leaves it. */
    internal fun keystoreKey(alias: String = ALIAS): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(alias, null) as? SecretKey)?.let { return it }
        val g = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        g.init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).setKeySize(256).build())
        return g.generateKey()
    }

    private const val ALIAS = "still-music-accounts"
    private lateinit var app: Context
    private val main = Handler(Looper.getMainLooper())
    private val prefs get() = app.getSharedPreferences("accounts", Context.MODE_PRIVATE)
    private val dir get() = File(app.noBackupFilesDir, "accounts")

    /** Tests stand in for the Keystore, the phone's plugins and the plugins' answers. */
    internal var sealer = Sealer { keystoreKey() }
    internal var plugins: () -> List<PhonePlugin> = { PluginHost.all.filter { it.trusted && it.on && it.manifest?.account == true } }
    internal var tell: (PhonePlugin, JSONObject) -> JSONObject = { p, args ->
        runCatching { JSONObject(PluginHost.call(p, "settings", args)) }.getOrElse { e -> if (e is org.json.JSONException) JSONObject() else throw e }
    }
    internal var fetch: (String, String, String) -> JSONObject = { base, token, id -> Home.request(base, "/api/plugins/${Home.enc(id)}/account", token, timeout = 5000, read = 15000) as JSONObject }
    /** How a plugin stands now (`settings {}`), asked with a short timeout: a keep never waits long for it. */
    internal var ask: (PhonePlugin) -> JSONObject = { p -> JSONObject(PluginHost.call(p, "settings", JSONObject(), timeoutMs = 5000)) }
    internal var clock: () -> Long = { SystemClock.elapsedRealtime() }
    /** Where work off the main thread goes (tests run it in place). */
    internal var later: (() -> Unit) -> Unit = { StillMusicApp.io(it) }

    /** At most one fetch again per account in this time, and one `settings {}` per plugin in [ASK_EVERY]. */
    internal const val REFETCH_EVERY = 5 * 60_000L
    internal const val ASK_EVERY = 60_000L
    private val refetchedAt = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private val askedAt = java.util.concurrent.ConcurrentHashMap<String, Long>()
    /** The home of the last sync, so an account can be fetched again between syncs. */
    @Volatile private var link: Pair<String, String>? = null

    /** Phone plugins using an account from home, by package (Settings shows it). */
    var using by mutableStateOf<Map<String, Using>>(emptyMap()); private set
    /** The account from home no longer works and the home's copy does not either: it needs a new sign-in on the computer. */
    var needsSignIn by mutableStateOf(false); private set
    @Volatile private var seen: Map<String, Using> = emptyMap()

    fun init(context: Context) {
        app = context.applicationContext
        // Added or switched on later: it gets the account at once, not at the next sync.
        PluginHost.onRefreshed = { StillMusicApp.io { follow(null, null, null) } }
        // A song that needs an account while one is kept: the kept copy may be stale.
        PluginHost.onNeedsAccount = { p -> stale(p) }
    }

    private fun file(id: String) = File(dir, MessageDigest.getInstance("SHA-256").digest(id.toByteArray()).joinToString("") { "%02x".format(it) }.take(24))
    private fun state(): JSONObject = runCatching { JSONObject(prefs.getString("state", "{}")!!) }.getOrDefault(JSONObject())
    private fun JSONObject.obj(k: String): JSONObject = optJSONObject(k) ?: JSONObject().also { put(k, it) }

    /**
     * Follows what the home says (blocking, off the main thread). `accounts`
     * null: a home from before accounts, or no sync just now; then only this
     * phone's plugins are brought up to date with what is kept here.
     */
    @Synchronized
    fun follow(base: String?, token: String?, accounts: JSONObject?) {
        val st = state()
        val homes = st.obj("homes")
        val sent = st.obj("sent")
        if (base != null && token != null) link = base to token
        if (accounts != null && base != null && token != null) {
            for (id in accounts.keys()) {
                val e = accounts.optJSONObject(id) ?: continue
                val rev = e.optLong("rev")
                val had = homes.optJSONObject(id)
                // How the home's own copy stands ("signed-in", "signed-out", or not known yet).
                had?.let { h -> e.optString("state").ifBlank { null }?.let { h.put("state", it) } ?: h.remove("state") }
                if (had != null && had.optLong("rev") == rev && file(id).exists()) continue
                runCatching {
                    val r = fetch(base, token, id)
                    val text = r.optString("cookies")
                    if (text.isBlank()) return@runCatching
                    dir.mkdirs()
                    val f = file(id)
                    val tmp = File(dir, "${f.name}.part")
                    tmp.writeBytes(sealer.seal(text.toByteArray()))
                    if (!tmp.renameTo(f)) { f.delete(); tmp.renameTo(f) }
                    homes.put(id, JSONObject().put("rev", r.optLong("rev", rev)).put("prefix", r.optString("prefix", e.optString("prefix")))
                        .apply { e.optString("state").ifBlank { null }?.let { put("state", it) } })
                }.onFailure { android.util.Log.w("StillAccounts", "could not fetch the account of $id: ${it.javaClass.simpleName}") }
            }
            // Gone at home: gone here.
            for (id in homes.keys().asSequence().toList()) if (!accounts.has(id)) { file(id).delete(); homes.remove(id) }
        }

        val now = plugins()
        val seen = mutableMapOf<String, Using>()
        val refused = mutableListOf<PhonePlugin>()
        for (p in now) {
            val id = homeOf(p, homes)
            val want = id?.let { "$it@${homes.optJSONObject(it)?.optLong("rev")}@${p.seen.version}" }
            val had = sent.optJSONObject(p.pkg)
            if (want == null) {
                if (had != null) runCatching { tell(p, JSONObject().put("cookies", JSONObject.NULL)) }.onSuccess { sent.remove(p.pkg) }
                continue
            }
            if (had?.optString("mark") == want) { seen[p.pkg] = usingOf(p, had); continue }
            runCatching {
                val cookies = String(sealer.open(file(id).readBytes()))
                val said = tell(p, JSONObject().put("cookies", cookies))
                val o = JSONObject().put("mark", want).put("account", said.optBoolean("account", true))
                    .put("premium", if (said.has("premium") && !said.isNull("premium")) said.optBoolean("premium") else JSONObject.NULL)
                sent.put(p.pkg, o)
                seen[p.pkg] = usingOf(p, o)
                if (o.optBoolean("account")) homes.optJSONObject(id)?.remove("refused") else refused += p
            }.onFailure { android.util.Log.w("StillAccounts", "${p.name} did not take the account: ${it.message}") }
        }
        // Plugins removed or switched off: given it again when they are back.
        val pkgs = now.map { it.pkg }.toSet()
        for (pkg in sent.keys().asSequence().toList()) if (pkg !in pkgs) sent.remove(pkg)
        prefs.edit().putString("state", st.toString()).apply()
        publish(seen, homes)
        // Said no to what the home has: perhaps a stale copy; fetched again (at most every five minutes).
        for (p in refused) later { refetch(p) }
    }

    /**
     * A plugin said its account does not work (`"account": false`, or a call
     * failed with `needs-account`): the account is fetched from the home again
     * and handed over, off the main thread.
     */
    fun stale(p: PhonePlugin) { later { refetch(p) } }

    /**
     * Fetches the account the home keeps for [p] again, whatever its rev, and
     * hands it over (blocking). Not more than once per [REFETCH_EVERY] per
     * account. True when a fresh copy works.
     */
    @Synchronized
    internal fun refetch(p: PhonePlugin): Boolean {
        val st = state()
        val homes = st.obj("homes")
        val sent = st.obj("sent")
        val id = homeOf(p, homes) ?: return false
        val h = homes.getJSONObject(id)
        val (base, token) = link ?: runCatching { Sync.base?.let { b -> Sync.token?.let { b to it } } }.getOrNull() ?: return false
        val now = clock()
        if (refetchedAt[id]?.let { now - it < REFETCH_EVERY } == true) return false
        // The home's own copy is signed out as well: fetching it again changes nothing.
        if (h.optString("state") == "signed-out") { publish(seen, homes); return false }
        refetchedAt[id] = now
        val r = runCatching { fetch(base, token, id) }.onFailure { android.util.Log.w("StillAccounts", "could not fetch the account of $id again: ${it.javaClass.simpleName}") }.getOrNull() ?: return false
        val text = r.optString("cookies")
        if (text.isBlank()) return false
        dir.mkdirs()
        val f = file(id)
        val tmp = File(dir, "${f.name}.part")
        tmp.writeBytes(sealer.seal(text.toByteArray()))
        if (!tmp.renameTo(f)) { f.delete(); tmp.renameTo(f) }
        val rev = r.optLong("rev", h.optLong("rev"))
        h.put("rev", rev)
        val said = runCatching { tell(p, JSONObject().put("cookies", text)) }
            .onFailure { android.util.Log.w("StillAccounts", "${p.name} did not take the account again: ${it.message}") }.getOrNull()
        val next = seen.toMutableMap()
        if (said != null) {
            val o = JSONObject().put("mark", "$id@$rev@${p.seen.version}").put("account", said.optBoolean("account", true))
                .put("premium", if (said.has("premium") && !said.isNull("premium")) said.optBoolean("premium") else JSONObject.NULL)
            sent.put(p.pkg, o)
            next[p.pkg] = usingOf(p, o)
            if (o.optBoolean("account")) h.remove("refused") else h.put("refused", true)
        }
        prefs.edit().putString("state", st.toString()).apply()
        publish(next, homes)
        return said?.optBoolean("account", true) == true
    }

    /**
     * Asks the plugins that were given an account how they stand (`settings
     * {}`): when the app comes to the front, and before a keep ([only] then).
     * One that says `"account": false` gets the account again ([refetch]).
     * Each plugin is asked at most once a minute; failures change nothing.
     */
    fun recheck(only: PhonePlugin? = null) {
        val sent = state().optJSONObject("sent") ?: return
        for (p in plugins()) {
            if (only != null && p.pkg != only.pkg) continue
            if (!sent.has(p.pkg)) continue
            val now = clock()
            if (askedAt[p.pkg]?.let { now - it < ASK_EVERY } == true) continue
            askedAt[p.pkg] = now
            val said = runCatching { ask(p) }.getOrNull() ?: continue
            if (!said.has("account")) continue
            if (!said.optBoolean("account")) refetch(p) else settled(p, said)
        }
    }

    /** A plugin says its account works: the line in Settings follows (Premium may have changed). */
    @Synchronized
    private fun settled(p: PhonePlugin, said: JSONObject) {
        val st = state()
        val homes = st.obj("homes")
        val o = st.obj("sent").optJSONObject(p.pkg) ?: return
        o.put("account", true).put("premium", if (said.has("premium") && !said.isNull("premium")) said.optBoolean("premium") else JSONObject.NULL)
        homeOf(p, homes)?.let { homes.optJSONObject(it)?.remove("refused") }
        prefs.edit().putString("state", st.toString()).apply()
        publish(seen + (p.pkg to usingOf(p, o)), homes)
    }

    /** What Settings shows: who uses an account, and whether one needs a new sign-in. */
    private fun publish(now: Map<String, Using>, homes: JSONObject) {
        seen = now
        val dead = homes.keys().asSequence().any { homes.optJSONObject(it)?.let { h -> h.optString("state") == "signed-out" || h.optBoolean("refused") } == true }
        main.post { using = now.filterValues { it.account }; needsSignIn = dead }
    }

    /** This phone left its home (or the home no longer knows it): every account is forgotten here and by the plugins. */
    @Synchronized
    fun forget() {
        val sent = state().optJSONObject("sent")
        for (p in plugins()) {
            if (sent?.has(p.pkg) != true) continue
            runCatching { tell(p, JSONObject().put("cookies", JSONObject.NULL)) }.onFailure { android.util.Log.w("StillAccounts", "${p.name} did not hear that the account is gone: ${it.message}") }
        }
        dir.listFiles()?.forEach { it.delete() }
        prefs.edit().remove("state").apply()
        link = null
        seen = emptyMap()
        refetchedAt.clear()
        askedAt.clear()
        main.post { using = emptyMap(); needsSignIn = false }
    }

    /** Whether any account is kept on this phone now. */
    fun any(): Boolean = state().optJSONObject("homes")?.length()?.let { it > 0 } == true

    /** The home's account for a phone plugin: the same id, else the same id prefix. */
    private fun homeOf(p: PhonePlugin, homes: JSONObject): String? {
        if (homes.has(p.id)) return p.id
        if (p.prefix.isBlank()) return null
        return homes.keys().asSequence().firstOrNull { homes.optJSONObject(it)?.optString("prefix") == p.prefix }
    }

    private fun usingOf(p: PhonePlugin, o: JSONObject) =
        Using(p.name, o.optBoolean("account", true), if (o.isNull("premium") || !o.has("premium")) null else o.optBoolean("premium"))
}
