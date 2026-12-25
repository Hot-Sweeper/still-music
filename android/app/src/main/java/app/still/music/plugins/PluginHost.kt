package app.still.music.plugins

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.Binder
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.still.music.StillMusicApp
import app.still.plugin.IStillPlugin
import app.still.plugin.IStillPluginCallback
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** A plugin call that did not work: its message is plain words; `code` as in SPEC.md (rate-limited, needs-account, not-found). */
class PluginError(message: String, val code: String? = null, val stopped: Boolean = false) : IOException(message)

/** A plugin APK found on this phone, and what this app makes of it. */
class PhonePlugin(
    val pkg: String,
    val service: ComponentName,
    val uid: Int,
    val manifest: PluginManifest?,
    /** Why it cannot be used whatever the person says (a broken manifest), or null. */
    val problem: String?,
    val seen: Trust.Seen,
    val verdict: Trust.Verdict,
    /** Switched on in Settings (only means something when trusted). */
    val on: Boolean,
) {
    val id get() = manifest?.id ?: pkg
    val name get() = manifest?.name?.ifBlank { null } ?: pkg
    val prefix get() = manifest?.idPrefix.orEmpty()
    val trusted get() = problem == null && verdict == Trust.Verdict.Trusted
    fun can(cap: String) = manifest?.can(cap) == true
}

/**
 * The plugins on this phone (SPEC.md, Android runtime): each its own APK in
 * its own sandbox, found by the action app.still.plugin.MUSIC_SOURCE, its
 * manifest read from its assets without running it, bound only once the
 * person added it, spoken to over the versioned AIDL contract with ids,
 * timeouts and cancellation, and bound again after it died (1, 2, 5, 10, 30,
 * then 60 s apart). Plugin code never runs in this app's process.
 */
object PluginHost {
    private lateinit var app: Context
    private val main = Handler(Looper.getMainLooper())
    private val prefs get() = app.getSharedPreferences("plugins", Context.MODE_PRIVATE)

    /** Every plugin APK found, in the person's order (Compose reads it). */
    var all by mutableStateOf<List<PhonePlugin>>(emptyList()); private set
    /** Plugins that answered with a contract this app does not speak: "Update this plugin". */
    var outdated by mutableStateOf<Set<String>>(emptySet()); private set
    var looked by mutableStateOf(false); private set

    /** Hears that the list was looked at again or a plugin was switched on (Accounts.kt hands it its account). */
    internal var onRefreshed: (() -> Unit)? = null
    /** Hears a call that failed with `needs-account` (Accounts.kt fetches a kept account again: it may be stale). */
    internal var onNeedsAccount: ((PhonePlugin) -> Unit)? = null

    /** Tests stand in for the phone's plugins (no Android, no binder). */
    internal var fake: ((PhonePlugin, String, JSONObject, ((JSONObject) -> Unit)?) -> String)? = null

    fun init(context: Context) {
        app = context.applicationContext
    }

    /** Trusted, switched on, in order, offering `cap`. */
    fun usable(cap: String): List<PhonePlugin> = all.filter { it.trusted && it.on && it.can(cap) && it.pkg !in outdated }

    /* ------------------------------------------------------------ finding */

    /** Looks for plugin APKs again (blocking: call off the main thread), then shows them. */
    fun refresh() {
        val found = runCatching { discover() }.onFailure { android.util.Log.w("StillPlugins", "discover", it) }.getOrDefault(emptyList())
        val order = order()
        val sorted = found.sortedWith(compareBy({ order.indexOf(it.pkg).let { i -> if (i < 0) Int.MAX_VALUE else i } }, { it.name.lowercase() }))
        main.post { all = sorted; looked = true; onRefreshed?.invoke() }
    }

    private fun discover(): List<PhonePlugin> {
        val pm = app.packageManager
        val services = pm.queryIntentServices(Intent(Contract.ACTION), PackageManager.GET_META_DATA)
        val pins = pins()
        return services.mapNotNull { ri ->
            val si = ri.serviceInfo ?: return@mapNotNull null
            if (si.packageName == app.packageName) return@mapNotNull null
            val manifest = runCatching { readManifest(si.packageName, si.metaData) }
            val m = manifest.getOrNull()
            val seen = seen(si.packageName, m) ?: return@mapNotNull null
            val pin = pins.optJSONObject(si.packageName)?.let(::pinOf)
            PhonePlugin(
                pkg = si.packageName, service = ComponentName(si.packageName, si.name), uid = si.applicationInfo.uid,
                manifest = m,
                problem = if (!si.exported) "its service is not open to Still Music" else manifest.exceptionOrNull()?.let { "its manifest cannot be read" } ?: m?.problem,
                seen = seen, verdict = Trust.judge(pin, seen),
                on = pins.optJSONObject(si.packageName)?.optBoolean("on", true) ?: false,
            )
        }
    }

    /** still-plugin.json from the APK's assets (or a raw resource), read without starting anything of it. */
    private fun readManifest(pkg: String, meta: android.os.Bundle?): PluginManifest {
        val res = app.packageManager.getResourcesForApplication(pkg)
        val rid = meta?.getInt(Contract.MANIFEST, 0) ?: 0
        val text = if (rid != 0) res.openRawResource(rid).use { it.readBytes() } else {
            val path = meta?.getString(Contract.MANIFEST)?.trim()?.removePrefix("/") ?: throw IOException("no manifest")
            if (path.contains("..")) throw IOException("bad path")
            res.assets.open(path).use { it.readNBytes(256 * 1024) }
        }
        return PluginManifest.parse(String(text, Charsets.UTF_8))
    }

    /** The APK as it is now: signer, the Android permissions it asks for, the hosts its manifest names. */
    private fun seen(pkg: String, m: PluginManifest?): Trust.Seen? = runCatching {
        val pm = app.packageManager
        val signed = pm.getPackageInfo(pkg, PackageManager.GET_SIGNING_CERTIFICATES).signingInfo ?: return null
        // The signers of the APK as installed now; several signers are all pinned together.
        val certs = signed.apkContentsSigners.map { Trust.fingerprint(it.toByteArray()) }.sorted()
        val info = pm.getPackageInfo(pkg, PackageManager.GET_PERMISSIONS)
        Trust.Seen(pkg, certs.joinToString(" + "), info.requestedPermissions.orEmpty().toSet(), m?.hosts.orEmpty().toSet(), m?.version ?: info.versionName.orEmpty())
    }.getOrNull()

    /* ------------------------------------------------------- trust and order */

    private fun pins(): JSONObject = runCatching { JSONObject(prefs.getString("pins", "{}")!!) }.getOrDefault(JSONObject())
    private fun pinOf(o: JSONObject) = Trust.Pin(
        o.optString("cert"), o.optJSONArray("hosts").strings(), o.optJSONArray("permissions").strings(), o.optString("version"),
    )
    private fun JSONArray?.strings(): Set<String> = this?.let { a -> (0 until a.length()).map { a.optString(it) }.toSet() }.orEmpty()
    fun order(): List<String> = runCatching { JSONArray(prefs.getString("order", "[]")).let { a -> (0 until a.length()).map { a.optString(it) } } }.getOrDefault(emptyList())

    /** The person said Add (or agreed again): pin what they saw, switch it on. */
    fun add(p: PhonePlugin) {
        if (p.problem != null || p.verdict is Trust.Verdict.Refused) return
        val pin = Trust.pinOf(p.seen)
        val pins = pins().put(p.pkg, JSONObject().put("cert", pin.cert).put("hosts", JSONArray(pin.hosts.sorted())).put("permissions", JSONArray(pin.permissions.sorted()))
            .put("version", pin.version).put("id", p.id).put("on", true).put("at", System.currentTimeMillis()))
        val order = order().filter { it != p.pkg } + p.pkg
        prefs.edit().putString("pins", pins.toString()).putString("order", JSONArray(order).toString()).apply()
        close(p.pkg)
        StillMusicApp.io { refresh() }
    }

    /** Removed here: not used any more and its pin forgotten (the APK stays until the person uninstalls it). */
    fun remove(p: PhonePlugin) {
        val pins = pins(); pins.remove(p.pkg)
        prefs.edit().putString("pins", pins.toString()).apply()
        close(p.pkg)
        StillMusicApp.io { refresh() }
    }

    fun setOn(p: PhonePlugin, on: Boolean) {
        val pins = pins()
        pins.optJSONObject(p.pkg)?.put("on", on) ?: return
        prefs.edit().putString("pins", pins.toString()).apply()
        if (!on) close(p.pkg)
        all = all.map { if (it.pkg == p.pkg) PhonePlugin(it.pkg, it.service, it.uid, it.manifest, it.problem, it.seen, it.verdict, on) else it }
        if (on) onRefreshed?.invoke()
    }

    /** Asked first: moved to the top. */
    fun first(p: PhonePlugin) {
        val order = listOf(p.pkg) + (order() + all.map { it.pkg }).distinct().filter { it != p.pkg }
        prefs.edit().putString("order", JSONArray(order).toString()).apply()
        all = listOf(p) + all.filter { it.pkg != p.pkg }
    }

    /* -------------------------------------------------------------- calls */

    private val links = ConcurrentHashMap<String, Link>()

    /**
     * One call, blocking (never on the main thread): the JSON answer, or a
     * PluginError. `progress` hears the plugin's events while it runs.
     */
    fun call(p: PhonePlugin, method: String, args: JSONObject, timeoutMs: Long = Contract.timeouts[method] ?: 30_000L, progress: ((JSONObject) -> Unit)? = null): String {
        try {
            fake?.let { return it(p, method, args, progress) }
            check(Looper.myLooper() != Looper.getMainLooper()) { "plugin calls block; not on the main thread" }
            if (!p.trusted || !p.on) throw PluginError("${p.name} is not added")
            val link = links.getOrPut(p.pkg) { Link(p) }
            return link.call(method, args.toString(), timeoutMs, progress)
        } catch (e: PluginError) {
            if (e.code == "needs-account") onNeedsAccount?.invoke(p)
            throw e
        }
    }

    /** Lets go of a plugin's binding (removed, switched off, signer changed). */
    private fun close(pkg: String) { links.remove(pkg)?.close("closed") }

    private class Pending(val progress: ((JSONObject) -> Unit)?) {
        val done = CountDownLatch(1)
        @Volatile var result: String? = null
        @Volatile var error: PluginError? = null
    }

    /** The binding to one plugin's service. */
    private class Link(val plugin: PhonePlugin) : ServiceConnection, IBinder.DeathRecipient {
        @Volatile private var binder: IStillPlugin? = null
        @Volatile private var bound = false
        @Volatile private var ready = CountDownLatch(1)
        @Volatile private var greeted = false
        private val pending = ConcurrentHashMap<String, Pending>()
        /** Calls answered already whose events still come (a stream says when it is complete after its answer). */
        private val lingering = ConcurrentHashMap<String, Pair<Pending, Long>>()
        @Volatile private var failures = 0
        @Volatile private var retryAt = 0L
        private val idle = Runnable { if (pending.isEmpty()) unbind() }

        private val callback = object : IStillPluginCallback.Stub() {
            private fun mine() = Binder.getCallingUid() == plugin.uid || Binder.getCallingUid() == android.os.Process.myUid()
            override fun progress(id: String?, json: String?) {
                if (!mine()) return
                val p = pending[id ?: return] ?: lingering[id]?.first ?: return
                val o = runCatching { JSONObject(json ?: "{}") }.getOrNull() ?: return
                runCatching { p.progress?.invoke(o) }
            }
            override fun result(id: String?, json: String?) {
                if (!mine()) return
                val p = pending.remove(id ?: return) ?: return
                // Its events may go on after the answer (a stream growing): heard for a while longer.
                val now = SystemClock.elapsedRealtime()
                lingering.entries.removeIf { now - it.value.second > 20 * 60_000L }
                if (p.progress != null) lingering[id] = p to now
                p.result = json ?: "null"; p.done.countDown()
            }
            override fun error(id: String?, message: String?) {
                if (!mine()) return
                val p = pending.remove(id ?: return) ?: return
                // A plain message, "code: message" when it means something (SPEC.md, Errors), or {"message","code"}.
                val o = message?.takeIf { it.trimStart().startsWith("{") }?.let { runCatching { JSONObject(it) }.getOrNull() }
                val coded = CODED.find(message.orEmpty())
                val text = o?.optString("message") ?: coded?.groupValues?.get(2) ?: message
                val code = o?.optString("code")?.ifBlank { null } ?: coded?.groupValues?.get(1)
                p.error = PluginError(text.orEmpty().ifBlank { "${plugin.name} could not do that" }.take(300), code)
                p.done.countDown()
            }
        }

        /** Bound and greeted, or a PluginError at once (no long hangs: the source layer goes on to the next). */
        private fun ensure(): IStillPlugin {
            binder?.let { if (greeted && it.asBinder().isBinderAlive) return it }
            if (SystemClock.elapsedRealtime() < retryAt) throw PluginError("${plugin.name} stopped; it starts again in a moment", stopped = true)
            synchronized(this) {
                binder?.let { if (greeted && it.asBinder().isBinderAlive) return it }
                // Checked again at every binding: an APK updated meanwhile by another signer, or asking for more, waits for the person.
                PluginHost.recheck(plugin)?.let { throw PluginError(it) }
                if (!bound) {
                    ready = CountDownLatch(1)
                    val ok = runCatching { app.bindService(Intent().setComponent(plugin.service), this, Context.BIND_AUTO_CREATE) }.getOrDefault(false)
                    if (!ok) { gaveUp(); throw PluginError("${plugin.name} cannot be started", stopped = true) }
                    bound = true
                }
                if (!ready.await(8, TimeUnit.SECONDS)) { unbind(); gaveUp(); throw PluginError("${plugin.name} does not start", stopped = true) }
                val b = binder ?: run { gaveUp(); throw PluginError("${plugin.name} stopped", stopped = true) }
                if (!greeted) {
                    val hello = runCatching { JSONObject(b.hello()) }.getOrElse { unbind(); gaveUp(); throw PluginError("${plugin.name} does not answer", stopped = true) }
                    val contract = hello.optInt("contract", -1)
                    if (contract != Contract.VERSION) {
                        PluginHost.markOutdated(plugin.pkg)
                        unbind()
                        throw PluginError("Update this plugin", code = "contract")
                    }
                    val id = hello.optJSONObject("manifest")?.optString("id")
                    if (id != null && id != plugin.id) { unbind(); throw PluginError("${plugin.name} answers as another plugin") }
                    greeted = true
                }
                failures = 0
                return b
            }
        }

        private fun gaveUp() {
            failures++
            val wait = longArrayOf(1, 2, 5, 10, 30, 60)[(failures - 1).coerceIn(0, 5)] * 1000
            retryAt = SystemClock.elapsedRealtime() + wait
        }

        fun call(method: String, json: String, timeoutMs: Long, progress: ((JSONObject) -> Unit)?): String {
            main.removeCallbacks(idle)
            val b = ensure()
            val id = UUID.randomUUID().toString()
            val p = Pending(progress)
            pending[id] = p
            try {
                b.call(id, method, json, callback)
                if (!p.done.await(timeoutMs, TimeUnit.MILLISECONDS)) {
                    pending.remove(id)
                    runCatching { b.cancel(id) }
                    throw PluginError("${plugin.name} took too long", code = "timeout")
                }
                p.error?.let { throw it }
                return p.result ?: "null"
            } catch (e: android.os.RemoteException) {
                pending.remove(id)
                throw PluginError("${plugin.name} stopped", stopped = true)
            } catch (e: InterruptedException) {
                pending.remove(id)
                runCatching { b.cancel(id) }
                throw PluginError("cancelled", code = "cancelled")
            } finally {
                // Let go of it after a quiet while; the next call binds again.
                if (pending.isEmpty()) { main.removeCallbacks(idle); main.postDelayed(idle, 3 * 60_000L) }
            }
        }

        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            if (service == null) return
            runCatching { service.linkToDeath(this, 0) }
            binder = IStillPlugin.Stub.asInterface(service)
            greeted = false
            ready.countDown()
        }

        override fun onServiceDisconnected(name: ComponentName?) = died()
        override fun binderDied() = died()
        override fun onBindingDied(name: ComponentName?) { died(); unbind() }
        override fun onNullBinding(name: ComponentName?) { ready.countDown(); unbind() }

        /** The plugin's process went away: whoever waits hears it now, the next call binds again (after the back-off). */
        private fun died() {
            binder = null; greeted = false
            // Android starts it again while it is bound: the next call waits for that.
            ready = CountDownLatch(1)
            gaveUp()
            fail("${plugin.name} stopped")
        }

        private fun fail(why: String) {
            val all = pending.values.toList(); pending.clear()
            for (p in all) { p.error = PluginError(why, stopped = true); p.done.countDown() }
        }

        private fun unbind() {
            if (bound) runCatching { app.unbindService(this) }
            bound = false; binder = null; greeted = false
        }

        fun close(why: String) { fail(why); main.post { unbind() } }
    }

    /** Null when the plugin may be bound now; else why not (signer or permissions changed since it was looked at). */
    internal fun recheck(p: PhonePlugin): String? {
        val now = seen(p.pkg, p.manifest) ?: return "${p.name} is not installed any more"
        val pin = pins().optJSONObject(p.pkg)?.let(::pinOf) ?: return "${p.name} is not added"
        val v = Trust.judge(pin, now)
        if (v != Trust.Verdict.Trusted) { StillMusicApp.io { refresh() }; return "${p.name} changed; look at it again in Settings" }
        return null
    }

    /** Error codes a plugin puts before its message: "rate-limited: try later". */
    private val CODED = Regex("^(rate-limited|needs-account|not-found|cancelled):\\s*(.*)$", RegexOption.DOT_MATCHES_ALL)

    internal fun markOutdated(pkg: String) { main.post { outdated = outdated + pkg } }
}
