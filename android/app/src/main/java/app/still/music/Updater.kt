package app.still.music

import app.still.kit.*
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONArray
import org.json.JSONObject
import app.still.kit.WhatsNewNotes
import java.io.File
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/** A newer Still Music offered by the home or the release source; [apk] is where its file is. */
data class Release(
    val versionCode: Int, val versionName: String, val size: Long, val sha256: String,
    val notes: List<String> = emptyList(), val apk: String = "",
    /** Where the release's What's new is (whatsnew.json beside the manifest unless it names another). */
    val whatsnew: String = "",
)

/** What a downloaded build says about itself: whose it is, which version, and who signed it. */
data class ApkFacts(val packageName: String, val versionCode: Long, val signers: Set<String>)

/** The build kept from before the last update (Settings, Go back to the previous version). */
data class KeptBuild(val versionCode: Int, val versionName: String)

/** Why an update did not go on, for the row's words. */
enum class UpdateProblem { Unreachable, Damaged, WrongKey, Allow, Failed }

/**
 * The plain rules of updating, without Android, so they are tested on the
 * computer (UpdaterTest). The design is Still's (still-ecosystem DESIGN.md,
 * Updates): one group, the same in every Still app.
 */
object Updates {
    /** "Checking" stays at least this long, so it reads. */
    const val CHECKING_MS = 600L
    /** Music paused while the app is in the background: this much quiet before an update installs. */
    const val QUIET_MS = 2 * 60_000L
    /** What's new: three lines at most, each short. */
    const val NOTES = 3
    private const val NOTE_CHARS = 120

    /**
     * Where the newest build is described: the home when one is paired (over Tailscale, like
     * everything else), otherwise the app's own release source, baked in at build time.
     */
    fun manifestUrl(paired: Boolean, homeBase: String?, release: String): String? =
        if (paired && !homeBase.isNullOrBlank()) "${homeBase.trimEnd('/')}/app/still-music.json"
        else release.trim().takeIf { it.isNotEmpty() }

    /** The only thing a check says about this phone: the app's name and version. */
    fun userAgent(versionName: String) = "StillMusic/$versionName"

    /** Up to three short lines from the manifest's optional `notes` (a list, or one text with line breaks). */
    fun notes(json: JSONObject): List<String> {
        val raw = when (val n = json.opt("notes")) {
            is JSONArray -> (0 until n.length()).map { n.optString(it) }
            is String -> n.split('\n')
            else -> emptyList()
        }
        return raw.map { it.trim().trimStart('-', '*', ' ').trim() }.filter { it.isNotEmpty() }
            .take(NOTES).map { if (it.length > NOTE_CHARS) it.take(NOTE_CHARS - 1).trimEnd() + "…" else it }
    }

    /** The release a manifest offers, when it is newer than [current]; old manifests (no notes, no apk) still work. */
    fun parse(json: JSONObject, current: Int, manifestUrl: String): Release? {
        val code = json.optInt("versionCode")
        if (code <= current) return null
        val apk = json.optString("apk").ifBlank { "still-music.apk" }
        val whatsnew = json.optString("whatsnew").ifBlank { "whatsnew.json" }
        fun near(rel: String) = runCatching { URI(manifestUrl).resolve(rel).toString() }.getOrDefault(rel)
        return Release(
            code, json.optString("versionName").ifBlank { code.toString() }, json.optLong("size"), json.optString("sha256").lowercase(),
            notes(json), near(apk), near(whatsnew),
        )
    }

    /**
     * The one rule for installing by itself: the switch is on, a checked build is waiting, and the
     * person is not using the app: it is not in front and nothing plays. Never mid use.
     */
    fun mayInstall(auto: Boolean, ready: Boolean, inFront: Boolean, playing: Boolean) = auto && ready && !inFront && !playing

    /** A build is ours when it carries every certificate the installed app is signed with (rotation keeps the old one in its lineage). */
    fun sameSigner(installed: Set<String>, apk: Set<String>?) = apk != null && installed.isNotEmpty() && apk.containsAll(installed)

    fun sha256(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(bytes).hex()
    fun ByteArray.hex() = joinToString("") { "%02x".format(it) }
}

/** What the updater needs from Android, so tests can stand in for it. */
interface UpdatePlatform {
    /** The package, version and signing certificates (SHA-256 of each) of a downloaded APK; null when it cannot be read. */
    fun inspect(apk: File): ApkFacts?
    /** The certificates the installed Still Music is signed with. */
    fun ownSigners(): Set<String>
    fun canInstall(): Boolean
    fun askToAllow()
    fun unmetered(): Boolean
    /** This app's own APK, kept as the previous build before an update replaces it. */
    fun ownApk(): File?
    fun install(release: Release, file: File)
}

/**
 * Updates, as Still does them everywhere (still-ecosystem DESIGN.md, Updates):
 *
 * - The newest build is described at `/app/still-music.json` (versionCode, versionName, sha256,
 *   size, and optional `notes` and `apk`) on the paired home, otherwise at the release source
 *   baked in at build time ([BuildConfig.RELEASE_URL]). A check sends nothing but the app's name
 *   and version: no token, no device id.
 * - Settings' version row checks now; "Checking" stays at least [Updates.CHECKING_MS].
 * - Update by itself (on by default): on an unmetered network the build downloads quietly and is
 *   verified; it installs only when the app is not in front and nothing plays ([Updates.mayInstall]):
 *   as you leave the app, when the music stops in the background, or in the background check.
 * - Every build is verified before it is applied: its sha256, then its signing certificate must be
 *   the installed app's, its package ours and its version the one offered.
 * - The previous build is kept (Android installs only forward, so it is kept, not installed back).
 * - Installing is a PackageInstaller session that makes Still Music the owner of its updates, so
 *   after the first confirmation later ones need none.
 */
class Updater(
    private val context: Context,
    private val platform: UpdatePlatform = AndroidUpdatePlatform(context),
    private val io: (() -> Unit) -> Unit = { StillMusicApp.io(it) },
    private val source: () -> String? = { Updates.manifestUrl(Sync.connected, Sync.base, BuildConfig.RELEASE_URL) },
) {
    private val main = Handler(Looper.getMainLooper())
    private val prefs = context.getSharedPreferences("still", Context.MODE_PRIVATE)
    private val dir get() = context.cacheDir
    private val keptDir get() = File(context.filesDir, "updates")

    /** A newer build the source offers. */
    var available by mutableStateOf<Release?>(null)
        private set
    /** [available], downloaded and verified, waiting for a quiet moment (or the Install button). */
    var ready by mutableStateOf<Release?>(null)
        private set
    /** 0..1 while downloading in front of you, null otherwise. */
    var progress by mutableStateOf<Float?>(null)
        private set
    var problem by mutableStateOf<UpdateProblem?>(null)
    /** Android's words when it said no. */
    var problemDetail by mutableStateOf<String?>(null)
        private set
    /** True while Settings' check asks. */
    var checking by mutableStateOf(false)
        private set
    /** The last check could not reach the source. */
    var unreachable by mutableStateOf(false)
        private set
    /** A check has answered since the app started (Settings' or a quiet one): only then the row says up to date. */
    var checked by mutableStateOf(false)
        private set
    /** Update by itself, on by default. */
    var auto by mutableStateOf(prefs.getBoolean("update-auto", true))
        private set
    /** The build kept from before the last update. */
    var previous by mutableStateOf<KeptBuild?>(null)
        private set

    /** Whether the app is on screen; installing waits until it is not. */
    @Volatile var inFront = false
        private set
    /** Whether music plays on this phone; installing waits until it does not. */
    @Volatile var playing = false
        private set
    @Volatile private var downloading = false
    @Volatile private var installing = false
    private val quietInstall = Runnable { maybeInstall() }

    init { previous = readKept() }

    private fun fileFor(r: Release) = File(dir, "update-${r.versionCode}.apk")

    /** Settings' switch. */
    fun useAuto(on: Boolean) {
        auto = on
        prefs.edit().putBoolean("update-auto", on).apply()
        if (on) fetchQuietly()
    }

    /** Settings' version row, tapped: asks now; "Checking" stays at least a moment, then the row says what it found. */
    fun checkNow() {
        if (checking || progress != null) return
        problem = null
        checking = true
        val started = SystemClock.uptimeMillis()
        val url = source()
        io {
            val found = if (url == null) Result.failure(IllegalStateException("no source")) else runCatching { fetch(url) }
            val wait = (Updates.CHECKING_MS - (SystemClock.uptimeMillis() - started)).coerceAtLeast(0L)
            main.postDelayed({
                found.onSuccess { offered(it) }
                unreachable = found.isFailure
                checking = false
            }, wait)
        }
    }

    /** A quiet check: on start, after connecting, in the background job. */
    fun check() {
        val url = source() ?: return
        io { runCatching { fetch(url) }.onSuccess { r -> main.post { offered(r) } } }
    }

    /** The newest build described at [url], when it is newer than this one; tidies old downloads. */
    fun fetch(url: String): Release? {
        val c = open(url)
        val json = try {
            if (c.responseCode != 200) throw IllegalStateException("answered ${c.responseCode}")
            JSONObject(c.inputStream.bufferedReader().use { it.readText() })
        } finally {
            c.disconnect()
        }
        val found = Updates.parse(json, BuildConfig.VERSION_CODE, url)
        // Old downloads go away once they are installed or replaced. Never while a download runs, and never
        // the coming update or its part file: a check during the download (the app coming back from the
        // install permission screen) used to delete it mid way.
        val keep = found?.let(::fileFor)?.name
        if (!downloading && progress == null) dir.listFiles { f -> f.name.startsWith("update") && (keep == null || !f.name.startsWith(keep)) }?.forEach { it.delete() }
        return found
    }

    internal fun offered(found: Release?) {
        checked = true
        if (found != available) { available = found; if (ready != found) ready = null }
        if (found == null) { ready = null; return }
        // Downloaded earlier and still there: verified again before it counts as ready.
        fetchQuietly()
    }

    /** Update by itself: download on an unmetered network, verify, then install when nobody is using the app. */
    fun fetchQuietly() {
        val release = available ?: return
        if (!auto || ready == release || downloading || progress != null || installing) return
        if (!fileFor(release).isFile && !platform.unmetered()) return
        downloading = true
        io {
            val r = runCatching { obtain(release, null) }
            main.post {
                downloading = false
                r.onSuccess { if (available == release) { ready = release; maybeInstall() } }
                r.onFailure { failed(it) }
            }
        }
    }

    /** The Install button: download (with progress) and verify if needed, then install now. */
    fun installNow() {
        val release = available ?: return
        if (progress != null || installing) return
        problem = null
        // Android asks once whether Still Music may install apps.
        if (!platform.canInstall()) { problem = UpdateProblem.Allow; platform.askToAllow(); return }
        progress = 0f
        io {
            val r = runCatching { obtain(release) { p -> main.post { if (progress != null) progress = p } } }
            main.post {
                r.onSuccess { ready = release; progress = 1f; apply(release) }
                r.onFailure { progress = null; failed(it) }
            }
        }
    }

    /** The app is in front (MainActivity onStart): nothing installs now. */
    fun cameToFront() {
        inFront = true
        main.removeCallbacks(quietInstall)
    }

    /** The app was left (MainActivity onStop): install now if a verified build waits and nothing plays. */
    fun left() {
        inFront = false
        maybeInstall()
    }

    /** Playback started or stopped on this phone (PlaybackService). */
    fun playingChanged(now: Boolean) {
        playing = now
        main.removeCallbacks(quietInstall)
        // Stopped while the app is in the background: install after a quiet while, unless it plays again or the app comes back.
        if (!now && !inFront) main.postDelayed(quietInstall, Updates.QUIET_MS)
    }

    /** Installs the verified build when [Updates.mayInstall] says so. */
    fun maybeInstall(): Boolean {
        val release = ready ?: return false
        if (installing || release != available) return false
        if (!Updates.mayInstall(auto, true, inFront, playing) || !platform.canInstall()) return false
        apply(release)
        return true
    }

    private fun apply(release: Release) {
        val file = fileFor(release)
        if (!file.isFile) { ready = null; progress = null; return }
        installing = true
        // Copying this build and writing the session are file work: off the main thread.
        io {
            keepPrevious()
            runCatching { platform.install(release, file) }.onFailure { e -> main.post { installing = false; progress = null; failed(e) } }
        }
    }

    /** Android's answer, from [InstallResult]. */
    fun finished(message: String?) {
        installing = false
        progress = null
        if (message != null) { problem = UpdateProblem.Failed; problemDetail = message }
    }

    /** Android wants a confirmation (the first update): on screen when the app is open, else a notification to tap. */
    fun confirm(intent: Intent, versionName: String) {
        installing = false
        progress = null
        if (inFront) { context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); return }
        if (Build.VERSION.SDK_INT >= 33 && context.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        manager.createNotificationChannel(NotificationChannel("updates", context.getString(R.string.updates), NotificationManager.IMPORTANCE_LOW))
        val tap = PendingIntent.getActivity(context, 1, intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        manager.notify(4750, android.app.Notification.Builder(context, "updates")
            .setSmallIcon(R.drawable.ic_download)
            .setContentTitle(context.getString(R.string.update_ready, versionName))
            .setContentText(context.getString(R.string.update_tap))
            .setContentIntent(tap)
            .setAutoCancel(true)
            .build())
    }

    private fun failed(error: Throwable) {
        problem = (error as? UpdateRefused)?.problem ?: UpdateProblem.Unreachable
        problemDetail = error.message
    }

    /**
     * The verified file for [release]: downloaded (into a .part file that only becomes the update once its
     * sha256 matches) unless it is already here, then checked again against its hash and signing key.
     */
    private fun obtain(release: Release, onProgress: ((Float) -> Unit)?): File {
        val file = fileFor(release)
        downloading = true
        try {
            if (!file.isFile || (release.size > 0 && file.length() != release.size)) download(release, file, onProgress)
            onProgress?.invoke(1f)
            verify(release, file)
            // What's new comes with the update and stays, so it shows after the install, offline too.
            runCatching { keepWhatsNew(release) }
            return file
        } finally {
            downloading = false
        }
    }

    private fun verify(release: Release, file: File) {
        if (release.sha256.isNotBlank() && hashOf(file) != release.sha256) {
            file.delete()
            throw UpdateRefused(UpdateProblem.Damaged, "sha256 does not match")
        }
        val facts = platform.inspect(file)
        val ours = facts != null && facts.packageName == context.packageName && facts.versionCode == release.versionCode.toLong()
        if (!ours || !Updates.sameSigner(platform.ownSigners(), facts?.signers)) {
            file.delete()
            throw UpdateRefused(UpdateProblem.WrongKey, "not signed with Still Music's key")
        }
    }

    private fun hashOf(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) { val n = input.read(buffer); if (n < 0) break; digest.update(buffer, 0, n) }
        }
        return with(Updates) { digest.digest().hex() }
    }

    private fun download(release: Release, file: File, onProgress: ((Float) -> Unit)?) {
        val partial = File(file.path + ".part")
        val c = open(release.apk)
        val digest = MessageDigest.getInstance("SHA-256")
        try {
            if (c.responseCode != 200) throw IllegalStateException("answered ${c.responseCode}")
            val total = c.contentLengthLong.takeIf { it > 0 } ?: release.size
            var done = 0L
            var shown = 0f
            c.inputStream.use { input ->
                partial.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        done += read
                        // A build never grows past the size its manifest names: the phone's storage is not filled.
                        if (release.size > 0 && done > release.size) throw UpdateRefused(UpdateProblem.Damaged, "bigger than its manifest says")
                        output.write(buffer, 0, read)
                        digest.update(buffer, 0, read)
                        val now = if (total > 0) (done.toFloat() / total).coerceIn(0f, 1f) else 0f
                        if (now - shown >= 0.02f) { shown = now; onProgress?.invoke(now) }
                    }
                }
            }
        } catch (error: Exception) {
            partial.delete()
            throw error
        } finally {
            c.disconnect()
        }
        val hash = with(Updates) { digest.digest().hex() }
        if (release.sha256.isNotBlank() && hash != release.sha256) {
            partial.delete()
            throw UpdateRefused(UpdateProblem.Damaged, "sha256 does not match")
        }
        if (!partial.renameTo(file)) {
            partial.delete()
            throw IllegalStateException("the download could not be kept")
        }
    }

    /**
     * The release's whatsnew.json and its pictures, kept for [WhatsNew] under the new version's code. Only
     * notes for this very version, only plain file names from the same place: a release without notes, or
     * with broken ones, keeps nothing and the update goes on as before.
     */
    internal fun keepWhatsNew(release: Release) {
        if (release.whatsnew.isBlank()) return
        val dir = WhatsNew.dir(context, release.versionCode)
        if (File(dir, "whatsnew.json").isFile) return
        val c = open(release.whatsnew)
        val text = try {
            if (c.responseCode != 200) return
            val kept = java.io.ByteArrayOutputStream()
            if (!c.inputStream.use { copyAtMost(it, kept, NOTES_MAX) }) return
            kept.toString(Charsets.UTF_8.name())
        } finally {
            c.disconnect()
        }
        val json = JSONObject(text)
        val version = json.optString("version")
        if (version.isNotBlank() && version != release.versionName) return
        val tmp = File(dir.path + ".tmp").apply { deleteRecursively(); mkdirs() }
        val base = URI(release.whatsnew)
        for (src in WhatsNewNotes.mediaSources(text)) runCatching {
            val url = base.resolve(src)
            if (url.host != base.host || url.port != base.port) return@runCatching
            val m = open(url.toString())
            try {
                if (m.responseCode != 200 || m.contentLengthLong > MEDIA_MAX) return@runCatching
                // Also when the size is not said up front (chunked): never more than MEDIA_MAX on the phone.
                val file = File(tmp, WhatsNewNotes.mediaName(src)!!)
                if (!file.outputStream().use { out -> m.inputStream.use { copyAtMost(it, out, MEDIA_MAX) } }) file.delete()
            } finally {
                m.disconnect()
            }
        }
        File(tmp, "whatsnew.json").writeText(text)
        if (WhatsNewNotes.parse(text, tmp) == null) { tmp.deleteRecursively(); return }
        dir.deleteRecursively()
        tmp.renameTo(dir)
    }

    /** At most [max] bytes from [input] into [out]; false, stopping there, when it has more. */
    private fun copyAtMost(input: java.io.InputStream, out: java.io.OutputStream, max: Long): Boolean {
        val buffer = ByteArray(64 * 1024)
        var total = 0L
        while (true) {
            val n = input.read(buffer)
            if (n < 0) return true
            total += n
            if (total > max) return false
            out.write(buffer, 0, n)
        }
    }

    /** Before an update replaces this build, a copy of it stays (one, the last). */
    private fun keepPrevious() {
        runCatching {
            val own = platform.ownApk() ?: return
            keptDir.mkdirs()
            val tmp = File(keptDir, "previous.apk.tmp")
            own.inputStream().use { input -> tmp.outputStream().use { input.copyTo(it) } }
            tmp.renameTo(File(keptDir, "previous.apk"))
            File(keptDir, "previous.json").writeText(JSONObject().put("versionCode", BuildConfig.VERSION_CODE).put("versionName", BuildConfig.VERSION_NAME).toString())
        }
    }

    /** The kept build, once this one is newer than it (a copy made for an update that never installed is no previous build). */
    private fun readKept(): KeptBuild? = runCatching {
        val note = File(keptDir, "previous.json")
        if (!note.isFile || !File(keptDir, "previous.apk").isFile) return null
        val json = JSONObject(note.readText())
        KeptBuild(json.getInt("versionCode"), json.optString("versionName")).takeIf { it.versionCode < BuildConfig.VERSION_CODE }
    }.getOrNull()

    private fun open(url: String) = (URL(url).openConnection() as HttpURLConnection).apply {
        connectTimeout = 12000
        readTimeout = 60000
        useCaches = false
        // Nothing but the app's name and version: Android's default would add the phone's model and build.
        setRequestProperty("User-Agent", Updates.userAgent(BuildConfig.VERSION_NAME))
        setRequestProperty("Accept", "*/*")
    }

    companion object {
        private const val JOB = 4750
        /** A picture or clip in What's new is never bigger than this. */
        private const val MEDIA_MAX = 8L * 1024 * 1024
        /** whatsnew.json itself: a few KB; anything past this is not notes. */
        private const val NOTES_MAX = 256L * 1024

        /** The background check: every six hours on an unmetered network, also when the app is not open. */
        fun schedule(context: Context) {
            val jobs = context.getSystemService(JobScheduler::class.java) ?: return
            if (jobs.getPendingJob(JOB) != null) return
            jobs.schedule(
                JobInfo.Builder(JOB, ComponentName(context, UpdateJob::class.java))
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_UNMETERED)
                    .setRequiresBatteryNotLow(true)
                    .setPeriodic(TimeUnit.HOURS.toMillis(6))
                    .setPersisted(true)
                    .build()
            )
        }
    }
}

/** An update that was refused for a reason the row can say. */
class UpdateRefused(val problem: UpdateProblem, message: String) : Exception(message)

/** Android's side of updating: reading an APK's signature, the install session, the network. */
class AndroidUpdatePlatform(private val context: Context) : UpdatePlatform {
    override fun inspect(apk: File): ApkFacts? {
        val info = context.packageManager.getPackageArchiveInfo(apk.path, PackageManager.PackageInfoFlags.of(PackageManager.GET_SIGNING_CERTIFICATES.toLong())) ?: return null
        val s = info.signingInfo ?: return ApkFacts(info.packageName, info.longVersionCode, emptySet())
        // The signers, and with a single signer its whole lineage (a rotated key keeps the old one there).
        val certs: List<android.content.pm.Signature> = s.apkContentsSigners.orEmpty().toList() +
            (if (s.hasMultipleSigners()) emptyList() else s.signingCertificateHistory.orEmpty().toList())
        val signers = certs.map { Updates.sha256(it.toByteArray()) }.toSet()
        return ApkFacts(info.packageName, info.longVersionCode, signers)
    }

    override fun ownSigners(): Set<String> {
        val info = context.packageManager.getPackageInfo(context.packageName, PackageManager.PackageInfoFlags.of(PackageManager.GET_SIGNING_CERTIFICATES.toLong()))
        return info.signingInfo?.apkContentsSigners.orEmpty().map { Updates.sha256(it.toByteArray()) }.toSet()
    }

    override fun canInstall() = context.packageManager.canRequestPackageInstalls()

    override fun askToAllow() {
        context.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    override fun unmetered() = context.getSystemService(ConnectivityManager::class.java)?.let { it.activeNetwork != null && !it.isActiveNetworkMetered } == true

    override fun ownApk(): File? = context.applicationInfo.sourceDir?.let(::File)?.takeIf { it.isFile && context.applicationInfo.splitSourceDirs.isNullOrEmpty() }

    override fun install(release: Release, file: File) {
        val installer = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(context.packageName)
            setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
            // Still Music becomes the one that updates Still Music, so later updates need no confirmation.
            if (Build.VERSION.SDK_INT >= 34) setRequestUpdateOwnership(true)
            setInstallReason(PackageManager.INSTALL_REASON_USER)
        }
        val id = installer.createSession(params)
        installer.openSession(id).use { session ->
            session.openWrite("still-music.apk", 0, file.length()).use { out ->
                file.inputStream().use { it.copyTo(out) }
                session.fsync(out)
            }
            val result = Intent(context, InstallResult::class.java).putExtra("version", release.versionName)
            val pending = PendingIntent.getBroadcast(context, id, result, PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            session.commit(pending.intentSender)
        }
    }
}

/** Android's answer about an update: confirm it, or what went wrong. */
class InstallResult : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val updater = StillMusicApp.instance.updater
        when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                val confirm = intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java) ?: return
                updater.confirm(confirm, intent.getStringExtra("version").orEmpty())
            }
            PackageInstaller.STATUS_SUCCESS -> updater.finished(null)
            else -> updater.finished(intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: "Android said no")
        }
    }
}

/** The background check: the newest build, fetched on Wi-Fi and installed while the app is closed and quiet. */
class UpdateJob : JobService() {
    override fun onStartJob(params: JobParameters): Boolean {
        val updater = StillMusicApp.instance.updater
        Thread {
            runCatching {
                val url = Updates.manifestUrl(Sync.connected, Sync.base, BuildConfig.RELEASE_URL) ?: return@runCatching
                val found = updater.fetch(url)
                Handler(Looper.getMainLooper()).post { updater.offered(found) }
            }
            jobFinished(params, false)
        }.start()
        return true
    }

    override fun onStopJob(params: JobParameters) = false
}
