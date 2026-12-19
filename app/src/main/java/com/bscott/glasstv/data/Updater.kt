package com.bscott.glasstv.data

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import com.bscott.glasstv.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.security.MessageDigest

/**
 * In-app updates from the GitHub "latest" release, so new builds don't need Downloader.
 * The release body starts with "Build N"; N is compared with this app's version code.
 *
 * Before an update is handed to the installer it must:
 *  - match the SHA-256 GitHub publishes for the file (so a damaged or swapped download is refused),
 *  - be Halo (same package name), not older than this build, and signed with the same key.
 */
object Updater {

    data class Release(
        val build: Int,
        val apkUrl: String,
        /** Lower-case hex SHA-256 from GitHub, when it gives one. */
        val sha256: String? = null,
        val size: Long = -1,
        /** What changed (the release text after the "Build N" line). */
        val notes: String = "",
    )

    const val ASSET = "GlassTV.apk"
    private const val API = "https://api.github.com/repos/${BuildConfig.UPDATE_REPO}/releases/tags/latest"

    val currentBuild: Int get() = BuildConfig.VERSION_CODE
    val currentVersion: String get() = BuildConfig.VERSION_NAME

    suspend fun latest(): Release = withContext(Dispatchers.IO) {
        val req = Request.Builder().url(API).header("Accept", "application/vnd.github+json").header("User-Agent", "Halo").build()
        Net.client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw IOException("GitHub said HTTP ${resp.code}")
            parseRelease(resp.body?.string().orEmpty())
        }
    }

    /** Reads GitHub's release JSON (separate so it can be tested). */
    fun parseRelease(text: String): Release {
        val json = JSONObject(text)
        val body = json.optString("body")
        val build = Regex("""Build (\d+)""").find(body)?.groupValues?.get(1)?.toIntOrNull()
            ?: throw IOException("No build number on the release")
        val assets = json.optJSONArray("assets")
        val list = (0 until (assets?.length() ?: 0)).mapNotNull { assets?.optJSONObject(it) }
        val asset = list.firstOrNull { it.optString("name") == ASSET }
            ?: list.firstOrNull { it.optString("name").endsWith(".apk") }
            ?: throw IOException("No APK on the release")
        val url = asset.optString("browser_download_url")
        if (!url.startsWith("https://")) throw IOException("Update link isn't secure")
        val sha = asset.optString("digest").takeIf { it.startsWith("sha256:") }?.removePrefix("sha256:")?.lowercase()
            ?.takeIf { it.matches(Regex("[0-9a-f]{64}")) }
        val notes = body.lines().drop(1).joinToString("\n").trim()
        return Release(build, url, sha, asset.optLong("size", -1L), notes)
    }

    /** Downloads and checks the APK, reporting 0..1 progress. */
    suspend fun download(context: Context, release: Release, onProgress: (Float) -> Unit): File = withContext(Dispatchers.IO) {
        val dir = File(context.cacheDir, "updates").apply { mkdirs() }
        dir.listFiles()?.forEach { it.delete() }
        val target = File(dir, "Halo-${release.build}.apk")
        val digest = MessageDigest.getInstance("SHA-256")
        val req = Request.Builder().url(release.apkUrl).header("User-Agent", "Halo").build()
        Net.client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw IOException("Download failed: HTTP ${resp.code}")
            val body = resp.body ?: throw IOException("Empty download")
            val total = body.contentLength().takeIf { it > 0 } ?: release.size
            body.byteStream().use { input ->
                target.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024)
                    var done = 0L
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        digest.update(buf, 0, n)
                        done += n
                        if (total > 0) onProgress((done.toFloat() / total).coerceIn(0f, 1f))
                    }
                }
            }
        }
        if (release.size > 0 && target.length() != release.size) {
            target.delete(); throw IOException("Download was incomplete – try again")
        }
        val got = digest.digest().joinToString("") { "%02x".format(it) }
        if (release.sha256 != null && got != release.sha256) {
            target.delete()
            Diag.log("Update", "Download didn't match GitHub's checksum – refused")
            throw IOException("Download was damaged (checksum mismatch) – try again")
        }
        verifyPackage(context, target, release.build)
        target
    }

    /** Refuses an APK that isn't Halo, is older, or is signed with a different key. */
    private fun verifyPackage(context: Context, apk: File, expectedBuild: Int) {
        val pm = context.packageManager
        val flags = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else @Suppress("DEPRECATION") PackageManager.GET_SIGNATURES
        val archive = pm.getPackageArchiveInfo(apk.path, flags)
        if (archive == null) { apk.delete(); throw IOException("The download isn't a valid app") }
        if (archive.packageName != context.packageName) { apk.delete(); throw IOException("The download isn't Halo") }
        @Suppress("DEPRECATION")
        val code = if (Build.VERSION.SDK_INT >= 28) archive.longVersionCode.toInt() else archive.versionCode
        if (code < currentBuild) { apk.delete(); throw IOException("That's an older build ($code)") }
        if (code != expectedBuild) Diag.log("Update", "Release says build $expectedBuild, APK is $code")
        val installed = runCatching { pm.getPackageInfo(context.packageName, flags) }.getOrNull()
        val mine = installed?.let { signerDigests(it) }.orEmpty()
        val theirs = signerDigests(archive)
        // Only refuse on a definite mismatch (some older Fire OS versions don't report archive signers).
        if (mine.isNotEmpty() && theirs.isNotEmpty() && mine.intersect(theirs).isEmpty()) {
            apk.delete()
            Diag.log("Update", "Update signed with a different key – refused")
            throw IOException("The update isn't signed by Halo's key – not installed")
        }
    }

    private fun signerDigests(info: PackageInfo): Set<String> {
        @Suppress("DEPRECATION")
        val sigs = if (Build.VERSION.SDK_INT >= 28) {
            val s = info.signingInfo ?: return emptySet()
            if (s.hasMultipleSigners()) s.apkContentsSigners else s.signingCertificateHistory
        } else info.signatures
        return sigs.orEmpty().mapTo(HashSet()) { sig ->
            MessageDigest.getInstance("SHA-256").digest(sig.toByteArray()).joinToString("") { "%02x".format(it) }
        }
    }

    /** Leftover downloads from a finished update. */
    fun cleanUp(context: Context) {
        runCatching { File(context.cacheDir, "updates").listFiles()?.forEach { it.delete() } }
    }

    /** True if Android will let this app open the installer (Fire OS 7+ asks once per app). */
    fun canInstall(context: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.O || context.packageManager.canRequestPackageInstalls()

    /** Opens the system screen where "Install unknown apps" is allowed for Halo. */
    fun openInstallPermission(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val intent = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(intent) }
    }

    /** Hands the APK to the system installer (it updates in place and keeps settings). */
    fun install(context: Context, apk: File) {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", apk)
        val intent = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
    }
}
