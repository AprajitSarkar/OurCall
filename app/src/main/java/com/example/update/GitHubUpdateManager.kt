package com.example.update

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.example.BuildConfig
import com.example.MainActivity
import com.example.R
import com.example.data.PulseCallRepository
import com.example.diagnostics.AppDiagnosticsLogger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

data class GitHubReleaseInfo(
    val releaseKey: String,
    val repoSlug: String,
    val title: String,
    val tagName: String,
    val versionName: String,
    val versionCode: Int,
    val buildNumber: Int,
    val releaseNotes: String,
    val releasePageUrl: String,
    val apkDownloadUrl: String?,
    val apkSizeBytes: Long,
    val publishedAtIso: String,
    val publishedAtMillis: Long
)

data class UpdateUiState(
    val isChecking: Boolean = false,
    val availableUpdate: GitHubReleaseInfo? = null,
    val shouldPromptScreen: Boolean = false,
    val lastCheckedMillis: Long = 0L,
    val statusMessage: String = ""
)

/**
 * Play-Policy compliant GitHub Releases background update detector for OurCall.
 *
 * - Queries ONLY the public GitHub Releases HTTPS API (`api.github.com/repos/{owner}/{repo}/releases/latest`).
 * - Never requests `REQUEST_INSTALL_PACKAGES` and never downloads or executes APK binaries inside the app.
 * - When a newer build is detected in the background, surfaces an in-app Update Screen and notification
 *   that opens the verified GitHub Release URL externally via `Intent.ACTION_VIEW`.
 */
class GitHubUpdateManager(
    private val context: Context,
    private val repository: PulseCallRepository
) {
    companion object {
        const val EXTRA_OPEN_UPDATE = "ourcall_open_update_screen"
        private const val CHANNEL_UPDATES = "ourcall_app_updates"
        private const val NOTIFICATION_ID_UPDATE = 4901
        private const val BACKGROUND_POLL_INTERVAL_MS = 5L * 60L * 1000L // 5 minutes
        private const val RESUME_CHECK_MIN_GAP_MS = 60_000L // 60 seconds
        private val REPO_SLUG_REGEX = Regex("^[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+$")
        private val BUILD_NUMBER_REGEX = Regex("build:(\\d+)", RegexOption.IGNORE_CASE)
        private val VERSION_CODE_REGEX = Regex("versionCode:(\\d+)", RegexOption.IGNORE_CASE)
        private val SEMVER_REGEX = Regex("v?(\\d+)\\.(\\d+)\\.(\\d+)(?:\\.(\\d+))?")

        fun normalizeRepoSlug(raw: String): String {
            val trimmed = raw.trim()
                .removePrefix("https://github.com/")
                .removePrefix("http://github.com/")
                .removePrefix("github.com/")
                .removeSuffix(".git")
                .trim('/')
            val parts = trimmed.split("/").filter { it.isNotBlank() }
            return if (parts.size >= 2) "${parts[0]}/${parts[1]}" else trimmed
        }

        fun isValidRepoSlug(raw: String): Boolean {
            return REPO_SLUG_REGEX.matches(normalizeRepoSlug(raw))
        }

        fun isVerifiedGitHubUrl(url: String?): Boolean {
            if (url.isNullOrBlank()) return false
            val lower = url.trim().lowercase(Locale.US)
            return lower.startsWith("https://github.com/") ||
                lower.startsWith("https://objects.githubusercontent.com/") ||
                lower.startsWith("https://release-assets.githubusercontent.com/")
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var monitorJob: Job? = null
    private var lastNotifiedReleaseKey: String? = null

    private val _state = MutableStateFlow(UpdateUiState())
    val state: StateFlow<UpdateUiState> = _state.asStateFlow()

    fun startBackgroundMonitoring() {
        if (monitorJob?.isActive == true) return
        ensureNotificationChannel()
        monitorJob = scope.launch {
            // Brief startup delay so UI settles smoothly on launch
            delay(2500L)
            while (isActive) {
                val settings = repository.settingsFlow.first()
                val effectiveSlug = normalizeRepoSlug(
                    settings.githubRepoSlug.ifBlank { BuildConfig.GITHUB_REPO }
                )
                if (settings.autoCheckUpdates && isValidRepoSlug(effectiveSlug)) {
                    checkForUpdatesInternal(manual = false)
                }
                delay(BACKGROUND_POLL_INTERVAL_MS)
            }
        }
    }

    /**
     * Triggered from MainActivity.onResume() so newly published GitHub releases are detected
     * promptly when the user opens or returns to OurCall (throttled to once per 60 seconds).
     */
    fun checkIfStale() {
        val current = _state.value
        if (current.isChecking) return
        if (System.currentTimeMillis() - current.lastCheckedMillis < RESUME_CHECK_MIN_GAP_MS) return
        scope.launch {
            val settings = repository.settingsFlow.first()
            val effectiveSlug = normalizeRepoSlug(
                settings.githubRepoSlug.ifBlank { BuildConfig.GITHUB_REPO }
            )
            if (settings.autoCheckUpdates && isValidRepoSlug(effectiveSlug)) {
                checkForUpdatesInternal(manual = false)
            }
        }
    }

    fun checkNow(onResult: ((String) -> Unit)? = null) {
        scope.launch {
            val message = checkForUpdatesInternal(manual = true)
            if (onResult != null) {
                withContext(Dispatchers.Main.immediate) { onResult(message) }
            }
        }
    }

    fun openUpdateScreen() {
        if (_state.value.availableUpdate != null) {
            _state.update { it.copy(shouldPromptScreen = true) }
        }
    }

    fun dismissPromptForNow() {
        _state.update { it.copy(shouldPromptScreen = false) }
    }

    fun skipCurrentUpdate() {
        val current = _state.value.availableUpdate ?: return
        scope.launch {
            repository.setSkippedUpdateId(current.releaseKey)
            _state.update {
                it.copy(
                    shouldPromptScreen = false,
                    statusMessage = "Skipped ${current.title}"
                )
            }
        }
    }

    /**
     * Opens the verified GitHub Release / APK download page in the system browser
     * using `Intent.ACTION_VIEW` (Play-Policy compliant external link flow).
     */
    fun openExternalReleaseUrl(context: Context, release: GitHubReleaseInfo): Boolean {
        val targetUrl = release.apkDownloadUrl?.takeIf { isVerifiedGitHubUrl(it) }
            ?: release.releasePageUrl.takeIf { isVerifiedGitHubUrl(it) }
            ?: return false
        return try {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(targetUrl)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            true
        } catch (e: Exception) {
            AppDiagnosticsLogger.logError("Updates", "Failed to open GitHub release URL", e)
            false
        }
    }

    /**
     * Opens the verified GitHub Releases page suggested by a peer running a newer OurCall version.
     * Uses `Intent.ACTION_VIEW` to comply with Android/Google Play security policies (no in-app sideloading).
     */
    fun openPeerSuggestedRelease(
        context: Context,
        peerRepoSlug: String,
        fallbackLocalRepoSlug: String
    ): Boolean {
        val resolvedSlug = normalizeRepoSlug(
            peerRepoSlug.ifBlank { fallbackLocalRepoSlug }.ifBlank { BuildConfig.GITHUB_REPO }
        )
        if (!isValidRepoSlug(resolvedSlug)) return false

        if (isValidRepoSlug(peerRepoSlug) && fallbackLocalRepoSlug.isBlank()) {
            scope.launch {
                repository.setGithubRepoSlug(resolvedSlug)
                checkForUpdatesInternal(manual = false)
            }
        }

        val targetUrl = _state.value.availableUpdate
            ?.takeIf { normalizeRepoSlug(it.repoSlug).equals(resolvedSlug, ignoreCase = true) }
            ?.let { it.apkDownloadUrl?.takeIf { u -> isVerifiedGitHubUrl(u) } ?: it.releasePageUrl }
            ?.takeIf { isVerifiedGitHubUrl(it) }
            ?: "https://github.com/$resolvedSlug/releases/latest"

        return try {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(targetUrl)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            true
        } catch (e: Exception) {
            AppDiagnosticsLogger.logError("Updates", "Failed to open peer-suggested release URL", e)
            false
        }
    }

    private suspend fun checkForUpdatesInternal(manual: Boolean): String {
        val settings = repository.settingsFlow.first()
        val slug = normalizeRepoSlug(
            settings.githubRepoSlug.ifBlank { BuildConfig.GITHUB_REPO }
        )
        if (!REPO_SLUG_REGEX.matches(slug)) {
            val msg = "Link your GitHub repo (owner/repo) in Settings to check for updates."
            if (manual) {
                _state.update { it.copy(isChecking = false, statusMessage = msg) }
            }
            return msg
        }

        _state.update { it.copy(isChecking = true) }
        return try {
            val release = fetchLatestRelease(slug)
            val now = System.currentTimeMillis()
            if (release == null) {
                val msg = "No GitHub releases published yet for $slug"
                _state.update {
                    it.copy(
                        isChecking = false,
                        lastCheckedMillis = now,
                        statusMessage = msg
                    )
                }
                return msg
            }

            val isNewer = isRemoteReleaseNewer(release)
            val isSkipped = !manual && settings.skippedUpdateId == release.releaseKey

            if (isNewer) {
                val shouldPop = manual || !isSkipped
                _state.update {
                    it.copy(
                        isChecking = false,
                        availableUpdate = release,
                        shouldPromptScreen = shouldPop,
                        lastCheckedMillis = now,
                        statusMessage = "New update available: ${release.title}"
                    )
                }
                if (!manual && !isSkipped && lastNotifiedReleaseKey != release.releaseKey) {
                    lastNotifiedReleaseKey = release.releaseKey
                    postUpdateNotification(release)
                }
                "Update available: ${release.title}"
            } else {
                val msg = "You're up to date (v${BuildConfig.VERSION_NAME})"
                _state.update {
                    it.copy(
                        isChecking = false,
                        availableUpdate = null,
                        shouldPromptScreen = false,
                        lastCheckedMillis = now,
                        statusMessage = msg
                    )
                }
                msg
            }
        } catch (e: Exception) {
            AppDiagnosticsLogger.logError("Updates", "GitHub update check failed", e, "repo=$slug")
            val msg = "Unable to reach GitHub right now (offline or rate-limited)"
            _state.update {
                it.copy(
                    isChecking = false,
                    statusMessage = if (manual) msg else it.statusMessage
                )
            }
            msg
        }
    }

    private fun fetchLatestRelease(repoSlug: String): GitHubReleaseInfo? {
        val candidates = mutableListOf<GitHubReleaseInfo>()

        val latestJson = requestGitHubJson("https://api.github.com/repos/$repoSlug/releases/latest")
        if (latestJson != null && latestJson.trimStart().startsWith("{")) {
            parseReleaseJson(repoSlug, JSONObject(latestJson))?.let { candidates.add(it) }
        }

        // Also inspect up to 5 recent non-draft releases so pre-releases or out-of-order tags are never missed
        val listJson = requestGitHubJson("https://api.github.com/repos/$repoSlug/releases?per_page=5")
        if (listJson != null && listJson.trimStart().startsWith("[")) {
            val arr = JSONArray(listJson)
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                if (obj.optBoolean("draft", false)) continue
                parseReleaseJson(repoSlug, obj)?.let { candidates.add(it) }
            }
        }

        if (candidates.isNotEmpty()) {
            return candidates.maxWithOrNull { a, b -> compareReleases(a, b) }
        }

        // Rate-limit-free fallback: follow github.com/{owner}/{repo}/releases/latest 302 redirect header
        return fetchLatestReleaseViaRedirect(repoSlug)
    }

    private fun parseReleaseJson(repoSlug: String, releaseObj: JSONObject): GitHubReleaseInfo? {
        val htmlUrl = releaseObj.optString("html_url", "")
        if (!isVerifiedGitHubUrl(htmlUrl)) return null

        val tagName = releaseObj.optString("tag_name", "latest")
        val title = releaseObj.optString("name", "").ifBlank { "OurCall $tagName" }
        val body = releaseObj.optString("body", "").trim()
        val publishedIso = releaseObj.optString("published_at", "")

        var apkUrl: String? = null
        var apkSize = 0L
        var assetUpdatedIso = publishedIso
        val assets = releaseObj.optJSONArray("assets")
        if (assets != null) {
            for (i in 0 until assets.length()) {
                val asset = assets.optJSONObject(i) ?: continue
                val name = asset.optString("name", "")
                val downloadUrl = asset.optString("browser_download_url", "")
                if (name.endsWith(".apk", ignoreCase = true) && isVerifiedGitHubUrl(downloadUrl)) {
                    apkUrl = downloadUrl
                    apkSize = asset.optLong("size", 0L)
                    assetUpdatedIso = asset.optString("updated_at", publishedIso).ifBlank { publishedIso }
                    break
                }
            }
        }

        val parsedVersionName = parseVersionName(tagName, title, body)
        val parsedVersionCode = parseVersionCode(body)
        val parsedBuild = parseBuildNumber(tagName, title, body)
        val publishedMs = parseIso8601Millis(assetUpdatedIso).takeIf { it > 0L }
            ?: parseIso8601Millis(publishedIso)
        val releaseKey = "${tagName}_${parsedVersionName}_${parsedVersionCode}_${parsedBuild}_${assetUpdatedIso}"

        return GitHubReleaseInfo(
            releaseKey = releaseKey,
            repoSlug = repoSlug,
            title = title,
            tagName = tagName,
            versionName = parsedVersionName.ifBlank { tagName.removePrefix("v") },
            versionCode = parsedVersionCode,
            buildNumber = parsedBuild,
            releaseNotes = body.ifBlank { "New OurCall release published on GitHub." },
            releasePageUrl = htmlUrl,
            apkDownloadUrl = apkUrl,
            apkSizeBytes = apkSize,
            publishedAtIso = assetUpdatedIso,
            publishedAtMillis = publishedMs
        )
    }

    /**
     * Rate-limit-free fallback when api.github.com returns 403/429 (60 req/hr unauthenticated limit).
     * Inspects the 302 Location redirect from `https://github.com/{owner}/{repo}/releases/latest`,
     * e.g. `https://github.com/owner/repo/releases/tag/v1.3.0.14`.
     */
    private fun fetchLatestReleaseViaRedirect(repoSlug: String): GitHubReleaseInfo? {
        val conn = (URL("https://github.com/$repoSlug/releases/latest").openConnection() as HttpURLConnection).apply {
            requestMethod = "HEAD"
            instanceFollowRedirects = false
            connectTimeout = 8000
            readTimeout = 8000
            setRequestProperty("User-Agent", "OurCall-Android/${BuildConfig.VERSION_NAME}")
        }
        return try {
            val code = conn.responseCode
            val location = conn.getHeaderField("Location").orEmpty()
            if (code !in 300..399 || !location.contains("/releases/tag/")) {
                return null
            }
            val tag = location.substringAfter("/releases/tag/").substringBefore("?").substringBefore("#").trim()
            if (tag.isBlank() || !isVerifiedGitHubUrl(location)) return null

            val parsedVersionName = parseVersionName(tag, "", "")
            val parsedBuild = parseBuildNumber(tag, "", "")
            val normalizedVersion = parsedVersionName.ifBlank { tag.removePrefix("v") }
            val expectedApkUrl = "https://github.com/$repoSlug/releases/download/$tag/OurCall-$tag.apk"
            val verifiedApkUrl = expectedApkUrl.takeIf { urlExists(it) }

            GitHubReleaseInfo(
                releaseKey = "${tag}_${normalizedVersion}_0_${parsedBuild}_redirect",
                repoSlug = repoSlug,
                title = "OurCall $tag",
                tagName = tag,
                versionName = normalizedVersion,
                versionCode = 0,
                buildNumber = parsedBuild,
                releaseNotes = "New OurCall release $tag is available on GitHub Releases.",
                releasePageUrl = location,
                apkDownloadUrl = verifiedApkUrl,
                apkSizeBytes = 0L,
                publishedAtIso = "",
                publishedAtMillis = 0L
            )
        } catch (_: Exception) {
            null
        } finally {
            conn.disconnect()
        }
    }

    private fun urlExists(urlStr: String): Boolean {
        if (!isVerifiedGitHubUrl(urlStr)) return false
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            requestMethod = "HEAD"
            instanceFollowRedirects = false
            connectTimeout = 5000
            readTimeout = 5000
            setRequestProperty("User-Agent", "OurCall-Android/${BuildConfig.VERSION_NAME}")
        }
        return try {
            conn.responseCode in 200..399
        } catch (_: Exception) {
            false
        } finally {
            conn.disconnect()
        }
    }

    private fun compareReleases(a: GitHubReleaseInfo, b: GitHubReleaseInfo): Int {
        if (a.versionCode > 0 && b.versionCode > 0 && a.versionCode != b.versionCode) {
            return a.versionCode.compareTo(b.versionCode)
        }
        val ta = parseVersionTuple(a.versionName)
        val tb = parseVersionTuple(b.versionName)
        if (ta != null && tb != null) {
            val cmp = compareVersionTuples(ta, tb)
            if (cmp != 0) return cmp
        }
        if (a.buildNumber != b.buildNumber) {
            return a.buildNumber.compareTo(b.buildNumber)
        }
        return a.publishedAtMillis.compareTo(b.publishedAtMillis)
    }

    private fun requestGitHubJson(urlStr: String): String? {
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 8000
            readTimeout = 8000
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("User-Agent", "OurCall-Android/${BuildConfig.VERSION_NAME}")
        }
        return try {
            val code = conn.responseCode
            if (code in 200..299) {
                BufferedReader(InputStreamReader(conn.inputStream, Charsets.UTF_8)).use { it.readText() }
            } else {
                null
            }
        } finally {
            conn.disconnect()
        }
    }

    private fun parseVersionName(tagName: String, title: String, body: String): String {
        val match = SEMVER_REGEX.find(tagName) ?: SEMVER_REGEX.find(title) ?: SEMVER_REGEX.find(body)
        if (match != null) {
            val major = match.groupValues[1]
            val minor = match.groupValues[2]
            val patch = match.groupValues[3]
            val build = match.groupValues.getOrNull(4).orEmpty()
            return if (build.isNotBlank()) "$major.$minor.$patch.$build" else "$major.$minor.$patch"
        }
        return ""
    }

    private fun parseVersionCode(body: String): Int {
        return VERSION_CODE_REGEX.find(body)?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 0
    }

    private fun parseBuildNumber(tagName: String, title: String, body: String): Int {
        BUILD_NUMBER_REGEX.find(body)?.groupValues?.getOrNull(1)?.toIntOrNull()?.let { return it }
        val match = SEMVER_REGEX.find(tagName) ?: SEMVER_REGEX.find(title)
        match?.groupValues?.getOrNull(4)?.toIntOrNull()?.let { return it }
        return 0
    }

    private fun parseVersionTuple(versionStr: String): List<Int>? {
        val match = SEMVER_REGEX.find(versionStr) ?: return null
        return listOf(
            match.groupValues[1].toIntOrNull() ?: 0,
            match.groupValues[2].toIntOrNull() ?: 0,
            match.groupValues[3].toIntOrNull() ?: 0,
            match.groupValues.getOrNull(4)?.toIntOrNull() ?: 0
        )
    }

    private fun compareVersionTuples(a: List<Int>, b: List<Int>): Int {
        for (i in 0 until maxOf(a.size, b.size)) {
            val va = a.getOrElse(i) { 0 }
            val vb = b.getOrElse(i) { 0 }
            if (va != vb) return va.compareTo(vb)
        }
        return 0
    }

    private fun isRemoteReleaseNewer(remote: GitHubReleaseInfo): Boolean {
        // 1. Primary: exact Android versionCode comparison
        val localCode = BuildConfig.OURCALL_VERSION_CODE
        if (remote.versionCode > 0) {
            return remote.versionCode > localCode
        }
        // 2. Semantic version tuple comparison (e.g. 1.1.0.5 vs 1.1.0 or 1.2.0 vs 1.1.0.9)
        val remoteTuple = parseVersionTuple(remote.versionName)
        val localTuple = parseVersionTuple(BuildConfig.VERSION_NAME)
        if (remoteTuple != null && localTuple != null) {
            val cmp = compareVersionTuples(remoteTuple, localTuple)
            if (cmp != 0) return cmp > 0
        }
        // 3. Fallback: CI build number comparison
        val localBuild = BuildConfig.OURCALL_BUILD_NUMBER
        if (remote.buildNumber > 0) {
            if (remote.buildNumber > localBuild) return true
            if (remote.buildNumber < localBuild) return false
        }
        // 4. Last fallback: release asset upload time vs app install time (+2 min grace)
        val installedAt = getInstalledUpdateTimeMillis()
        return remote.publishedAtMillis > installedAt + 120_000L
    }

    private fun getInstalledUpdateTimeMillis(): Long {
        return try {
            val pkgInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.packageManager.getPackageInfo(
                    context.packageName,
                    PackageManager.PackageInfoFlags.of(0)
                )
            } else {
                @Suppress("DEPRECATION")
                context.packageManager.getPackageInfo(context.packageName, 0)
            }
            pkgInfo.lastUpdateTime
        } catch (_: Exception) {
            0L
        }
    }

    private fun parseIso8601Millis(iso: String): Long {
        if (iso.isBlank()) return 0L
        return try {
            val fmt = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply {
                timeZone = TimeZone.getTimeZone("UTC")
            }
            fmt.parse(iso)?.time ?: 0L
        } catch (_: Exception) {
            0L
        }
    }

    private fun ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val mgr = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            val channel = NotificationChannel(
                CHANNEL_UPDATES,
                "App Updates",
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = "Notifies when a new OurCall release is published on GitHub"
            }
            mgr.createNotificationChannel(channel)
        }
    }

    private fun postUpdateNotification(release: GitHubReleaseInfo) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        val openIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(EXTRA_OPEN_UPDATE, true)
        }
        val pi = PendingIntent.getActivity(
            context,
            NOTIFICATION_ID_UPDATE,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = NotificationCompat.Builder(context, CHANNEL_UPDATES)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("OurCall Update Available")
            .setContentText("${release.title} is ready on GitHub. Tap to view & install.")
            .setAutoCancel(true)
            .setContentIntent(pi)
            .build()
        try {
            NotificationManagerCompat.from(context).notify(NOTIFICATION_ID_UPDATE, notification)
        } catch (_: SecurityException) {
        }
    }
}
