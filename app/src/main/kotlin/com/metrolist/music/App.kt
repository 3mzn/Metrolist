/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.music

import android.app.ActivityManager
import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.os.Build
import android.os.Process
import android.widget.Toast
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.disk.DiskCache
import coil3.disk.directory
import coil3.memory.MemoryCache
import coil3.request.CachePolicy
import coil3.request.allowHardware
import coil3.request.crossfade
import androidx.hilt.work.HiltWorkerFactory
import androidx.work.Configuration
import com.metrolist.innertube.YouTube
import com.metrolist.innertube.models.ArtistConjunctions
import com.metrolist.innertube.models.YouTubeLocale
import com.metrolist.kugou.KuGou
import com.metrolist.lastfm.LastFM
import com.metrolist.music.BuildConfig
import com.metrolist.music.constants.*
import com.metrolist.music.di.ApplicationScope
import com.metrolist.music.extensions.toEnum
import com.metrolist.music.extensions.toInetSocketAddress
import com.metrolist.music.utils.CrashHandler
import com.metrolist.music.utils.ArtistNameAliases
import com.metrolist.music.utils.SongNotificationHelper
import com.metrolist.music.utils.YTPlayerUtils
import com.metrolist.music.utils.cipher.CipherDeobfuscator
import com.metrolist.music.utils.dataStore
import com.metrolist.music.utils.safeDataStoreEdit
import com.metrolist.music.utils.reportException
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreSettings
import com.google.firebase.firestore.PersistentCacheSettings
import dagger.hilt.android.HiltAndroidApp
import com.google.firebase.messaging.FirebaseMessaging
import com.metrolist.music.update.AppUpdateNotifier
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import okhttp3.Credentials
import timber.log.Timber
import java.io.File
import java.io.IOException
import java.net.Authenticator
import java.net.PasswordAuthentication
import java.net.Proxy
import java.util.Locale
import javax.inject.Inject
import javax.inject.Provider
import com.metrolist.music.social.AppForegroundTracker

@HiltAndroidApp
class App :
    Application(),
    SingletonImageLoader.Factory,
    Configuration.Provider {
    @Inject
    @ApplicationScope
    lateinit var applicationScope: CoroutineScope

    val appUpdateScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Inject
    lateinit var workerFactory: HiltWorkerFactory

    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder()
            .setWorkerFactory(workerFactory)
            .build()

    /**
     * Injected lazily on purpose. Hilt injects this Application in *every* process, and creating the
     * notifier reaches [FirebaseFirestore]. `FirebaseInitProvider` is a ContentProvider, so it only
     * runs in the main process — eagerly building this in the ":crash" process threw
     * "Default FirebaseApp is not initialized", which killed the crash reporter itself and turned any
     * crash into an unrecoverable restart loop that hid the original stack trace.
     */
    @Inject
    lateinit var songListenedRealTimeNotifier: Provider<com.metrolist.music.social.SongListenedRealTimeNotifier>

    @Inject
    lateinit var partnerHeartbeatMonitor: Provider<com.metrolist.music.social.PartnerHeartbeatMonitor>

    @Inject
    lateinit var inviteNotifier: Provider<com.metrolist.music.social.InviteNotifier>

    @Inject
    lateinit var sharedPlaylistSyncListener: Provider<com.metrolist.music.social.SharedPlaylistSyncListener>

    @Inject
    lateinit var spotifyMirrorRepository: com.metrolist.music.social.SpotifyMirrorRepository

    /**
     * False in the ":crash" process that hosts [com.metrolist.music.ui.screens.CrashActivity].
     *
     * Secondary process names carry a ":suffix"; the main process is named after the applicationId.
     * Defaults to true when the name can't be determined, so main-process behaviour is never skipped.
     */
    private val isMainProcess: Boolean
        get() {
            val processName = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                getProcessName()
            } else {
                getSystemService(ActivityManager::class.java)
                    ?.runningAppProcesses
                    ?.firstOrNull { it.pid == android.os.Process.myPid() }
                    ?.processName
            }
            return processName == null || !processName.contains(':')
        }

    /**
     * Enables Firestore offline persistence and starts the real-time "friend listened" notifier.
     *
     * Order matters: Firestore rejects a settings change once a query has been issued, and creating
     * the notifier registers a Firebase auth listener that starts querying as soon as the auth state
     * resolves. Settings therefore have to be applied first.
     */
    private fun initializeSocialFeatures() {
        val firestore = FirebaseFirestore.getInstance()
        firestore.firestoreSettings =
            FirebaseFirestoreSettings.Builder()
                .setSslEnabled(true)
                .setLocalCacheSettings(
                    PersistentCacheSettings.newBuilder()
                        .setSizeBytes(100 * 1024 * 1024) // 100MB cache
                        .build(),
                )
                .build()
        Timber.d("Firebase Firestore initialized with offline persistence")

        // Registers the auth listener that starts the worker on login and stops it on logout.
        songListenedRealTimeNotifier.get()

        // Registers its own auth listener: watches the partner's status document and repaints
        // the Partner widget on every change.
        partnerHeartbeatMonitor.get()

        // Lets background surfaces (gentle nudge) know when the app is visible on screen.
        AppForegroundTracker.register(this)

        // Live LT-invite delivery: banner in the foreground, notification when backgrounded.
        // start() attaches the Firestore listeners — get() alone does nothing.
        inviteNotifier.get().start()

        // SPEC_8: apply shared-playlist cloud diffs to local Room (and catch up after offline).
        // start() begins collecting; get() alone does nothing.
        sharedPlaylistSyncListener.get().start()
    }

    override fun onCreate() {
        super.onCreate()

        // CrashActivity runs in a separate process. Starting the full app there can make that
        // process claim WebView's data directory and crash the next main-process WebView.
        if (!isMainProcess) return

        // Install crash handler first
        CrashHandler.install(this)
        ArtistNameAliases.initialize(this)

        // Skipped in the ":crash" process, which has no Firebase and must not duplicate the auth
        // listener or the WorkManager jobs the notifier schedules.
        if (isMainProcess) {
            initializeSocialFeatures()
            // SPEC_SPOTIFY_MIRROR: 15-min intake pull (KEEP — survives reinstalls of the schedule).
            spotifyMirrorRepository.ensureScheduled()
            // Alive polling loop (process scope; no-ops with zero links).
            spotifyMirrorRepository.startAlivePolling()
        }

        if (BuildConfig.UPDATER_AVAILABLE) {
            // Channel creation is a binder call; keep it off the startup main thread
            // (upstream 07c3cc8ed). The FCM-arrival path creates the channel before posting anyway.
            appUpdateScope.launch { AppUpdateNotifier.createChannel(this@App) }
            applicationScope.launch {
                runCatching {
                    FirebaseMessaging.getInstance().subscribeToTopic(currentFlavorUpdateTopic())
                }.onFailure { Timber.tag("App").w(it, "subscribeToTopic failed") }
            }
            appUpdateScope.launch {
                runCatching {
                    delay(3000)
                    AppUpdateNotifier.checkForStartupUpdate(this@App)
                }.onFailure { Timber.tag("App").w(it, "startup update check failed") }
            }
        }

        // preferencesDataStore uses filesDir/datastore; proactive mkdir reduces failures on odd ROM states
        try {
            val datastoreDir = File(filesDir, "datastore")
            if (!datastoreDir.isDirectory && !datastoreDir.mkdirs()) {
                Timber.w("Could not create DataStore directory at ${datastoreDir.path}")
            }
        } catch (e: Exception) {
            Timber.e(e, "Failed to ensure DataStore directory")
        }

        // Plant logging BEFORE cipher init so the synchronous config-store load
        // (bundled asset + cached overlay) is captured, not just the async remote refresh.
        Timber.plant(Timber.DebugTree())

        // Initialize cipher deobfuscator for WEB_REMIX streaming
        CipherDeobfuscator.initialize(this)

        // Pre-read Coil cache size on background to avoid runBlocking in newImageLoader
        applicationScope.launch(Dispatchers.IO) {
            cachedCoilCacheSize = dataStore.data.map { it[MaxImageCacheSizeKey] ?: 512 }.first()
        }

        // تهيئة إعدادات التطبيق عند الإقلاع
        applicationScope.launch {
            // Apply settings (incl. YouTube.proxy) FIRST: the cipher/PoToken OkHttpClients are built
            // once and cached, so warming them before the proxy is set would snapshot a null proxy and
            // bypass a configured proxy for the whole session. Warm-up is launched only after this.
            initializeSettings()

            // Warm the cipher WebView off the first-play critical path. It needs no session, so kick it
            // as soon as settings settle (don't gate it behind visitorData — that's the bigger cold
            // cost). Best-effort; on failure the WebView is created lazily on first play.
            launch(Dispatchers.IO) {
                delay(1500)
                runCatching { CipherDeobfuscator.prewarm() }
            }

            // Warm the PoToken/BotGuard generator (the ~2-5s cold cost) once a session (visitorData) is
            // available; gate only this half on it. Best-effort and delayed so it never competes with startup.
            launch(Dispatchers.IO) {
                delay(2500)
                var waitedMs = 0
                while (YouTube.visitorData == null && waitedMs < 12_000) {
                    delay(500)
                    waitedMs += 500
                }
                runCatching { YTPlayerUtils.prewarmPoToken() }
            }

            YouTube.visitorPersistenceHook = { visitor ->
                try {
                    safeDataStoreEdit { settings ->
                        val existing = settings[VisitorDataKey]
                        if (existing.isNullOrBlank() || existing == "null") {
                            settings[VisitorDataKey] = visitor
                        }
                    }
                } catch (e: IOException) {
                    Timber.e(e, "DataStore write failed for bootstrapped visitor data")
                }
            }

            observeSettingsChanges()
        }
    }

    private suspend fun initializeSettings() {
        val settings = dataStore.data.first()
        val locale = Locale.getDefault()
        val languageTag = locale.language

        ArtistConjunctions.conjunctions = listOf(
            R.string.and,
        ).mapNotNull { id ->
            runCatching { getString(id) }.getOrNull()
        }

        YouTube.locale =
            YouTubeLocale(
                gl =
                    settings[ContentCountryKey]?.takeIf { it != SYSTEM_DEFAULT }
                        ?: locale.country.takeIf { it in CountryCodeToName }
                        ?: "US",
                hl =
                    settings[ContentLanguageKey]?.takeIf { it != SYSTEM_DEFAULT }
                        ?: locale.language.takeIf { it in LanguageCodeToName }
                        ?: languageTag.takeIf { it in LanguageCodeToName }
                        ?: "en",
            )

        if (languageTag == "zh-TW") {
            KuGou.useTraditionalChinese = true
        }

        // Initialize LastFM with API keys from BuildConfig (GitHub Secrets)
        LastFM.initialize(
            apiKey = BuildConfig.LASTFM_API_KEY.takeIf { it.isNotEmpty() } ?: "",
            secret = BuildConfig.LASTFM_SECRET.takeIf { it.isNotEmpty() } ?: "",
        )

        if (settings[ProxyEnabledKey] == true) {
            val username = settings[ProxyUsernameKey].orEmpty()
            val password = settings[ProxyPasswordKey].orEmpty()
            val type = settings[ProxyTypeKey].toEnum(defaultValue = Proxy.Type.HTTP)

            if (username.isNotEmpty() || password.isNotEmpty()) {
                if (type == Proxy.Type.HTTP) {
                    YouTube.proxyAuth = Credentials.basic(username, password)
                } else {
                    Authenticator.setDefault(
                        object : Authenticator() {
                            override fun getPasswordAuthentication(): PasswordAuthentication =
                                PasswordAuthentication(username, password.toCharArray())
                        },
                    )
                }
            }
            try {
                settings[ProxyUrlKey]?.let {
                    YouTube.proxy = Proxy(type, it.toInetSocketAddress())
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    Toast.makeText(this@App, getString(R.string.failed_to_parse_proxy), Toast.LENGTH_SHORT).show()
                }
                reportException(e)
            }
        }

        YouTube.useLoginForBrowse = settings[UseLoginForBrowse] ?: true

        val channel =
            NotificationChannel(
                "updates",
                getString(R.string.update_channel_name),
                NotificationManager.IMPORTANCE_DEFAULT,
            ).apply {
                description = getString(R.string.update_channel_desc)
            }
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(channel)

        val songListenedChannel =
            NotificationChannel(
                SongNotificationHelper.CHANNEL_ID,
                getString(R.string.song_listened_channel_name),
                NotificationManager.IMPORTANCE_DEFAULT,
            ).apply {
                description = getString(R.string.song_listened_channel_description)
            }
        nm.createNotificationChannel(songListenedChannel)
    }

    private fun observeSettingsChanges() {
        applicationScope.launch(Dispatchers.IO) {
            dataStore.data
                .map { it[VisitorDataKey] }
                .distinctUntilChanged()
                .collect { visitorData ->
                    YouTube.visitorData = visitorData?.takeIf { it != "null" }
                        ?: YouTube.visitorData().getOrNull()?.also { newVisitorData ->
                            try {
                                safeDataStoreEdit { settings ->
                                    settings[VisitorDataKey] = newVisitorData
                                }
                            } catch (e: IOException) {
                                Timber.e(e, "DataStore write failed for visitor data")
                                reportException(e)
                            }
                        }
                }
        }

        applicationScope.launch(Dispatchers.IO) {
            dataStore.data
                .map { it[DataSyncIdKey] }
                .distinctUntilChanged()
                .collect { dataSyncId ->
                    YouTube.dataSyncId =
                        dataSyncId?.let {
                            it.takeIf { !it.contains("||") }
                                ?: it.takeIf { it.endsWith("||") }?.substringBefore("||")
                                ?: it.substringAfter("||")
                        }
                }
        }

        applicationScope.launch(Dispatchers.IO) {
            dataStore.data
                .map { it[InnerTubeAuthUserKey] ?: "0" }
                .distinctUntilChanged()
                .collect { authUser ->
                    YouTube.authUser = authUser
                }
        }

        applicationScope.launch(Dispatchers.IO) {
            dataStore.data
                .map { it[InnerTubeCookieKey] }
                .distinctUntilChanged()
                .collect { cookie ->
                    try {
                        YouTube.cookie = cookie
                    } catch (e: Exception) {
                        Timber.e(e, "Could not parse cookie. Clearing existing cookie.")
                        forgetAccount(this@App)
                    }
                }
        }

        applicationScope.launch(Dispatchers.IO) {
            dataStore.data
                .map { it[LastFMSessionKey] }
                .distinctUntilChanged()
                .collect { session ->
                    try {
                        LastFM.sessionKey = session
                    } catch (e: Exception) {
                        Timber.e("Error while loading last.fm session key. %s", e.message)
                    }
                }
        }

        applicationScope.launch(Dispatchers.IO) {
            var lastGl: String? = null
            dataStore.data
                .map { Triple(it[ContentCountryKey], it[ContentLanguageKey], it[AppLanguageKey]) }
                .distinctUntilChanged()
                .collect { (contentCountry, contentLanguage, appLanguage) ->
                    val systemLocale = Locale.getDefault()
                    val effectiveAppLocale =
                        appLanguage
                            ?.takeUnless { it == SYSTEM_DEFAULT }
                            ?.let { Locale.forLanguageTag(it) }
                            ?: systemLocale

                    val gl =
                        contentCountry?.takeIf { it != SYSTEM_DEFAULT }
                            ?: effectiveAppLocale.country.takeIf { it in CountryCodeToName }
                            ?: systemLocale.country.takeIf { it in CountryCodeToName }
                            ?: "US"
                    val hl =
                        contentLanguage?.takeIf { it != SYSTEM_DEFAULT }
                            ?: effectiveAppLocale.toLanguageTag().takeIf { it in LanguageCodeToName }
                            ?: effectiveAppLocale.language.takeIf { it in LanguageCodeToName }
                            ?: "en"

                    // Country change drops the previous region's visitor (upstream #6337).
                    if (lastGl != null && lastGl != gl) {
                        try {
                            safeDataStoreEdit { settings -> settings.remove(VisitorDataKey) }
                        } catch (e: IOException) {
                            Timber.e(e, "DataStore write failed clearing visitor data")
                        }
                        YouTube.visitorData = null
                    }
                    lastGl = gl

                    YouTube.locale = YouTubeLocale(gl = gl, hl = hl)
                    YouTube.regionOverrideActive = false
                }
        }
    }

    @Volatile
    private var cachedCoilCacheSize: Int? = null

    override fun newImageLoader(context: PlatformContext): ImageLoader {
        val cacheSize = cachedCoilCacheSize ?: runBlocking {
            dataStore.data.map { it[MaxImageCacheSizeKey] ?: 512 }.first()
        }
        return ImageLoader
            .Builder(this)
            .apply {
                crossfade(true)
                allowHardware(Build.VERSION.SDK_INT >= Build.VERSION_CODES.P)
                // Memory cache for fast image loading (prevents network requests on recomposition)
                memoryCache {
                    MemoryCache
                        .Builder()
                        .maxSizePercent(context, 0.15)
                        .build()
                }
                if (cacheSize == 0) {
                    diskCachePolicy(CachePolicy.DISABLED)
                } else {
                    diskCache(
                        DiskCache
                            .Builder()
                            .directory(cacheDir.resolve("coil"))
                            .maxSizeBytes(cacheSize * 1024 * 1024L)
                            .build(),
                    )
                    // Allow reading from disk cache as fallback when network is unavailable
                    networkCachePolicy(CachePolicy.ENABLED)
                }
            }.build()
    }

    private fun currentFlavorUpdateTopic(): String = when (BuildConfig.FLAVOR) {
        "gms" -> "metrolist_gms_updates"
        "foss" -> "metrolist_foss_updates"
        else -> error("UPDATER_AVAILABLE=true but flavor=${BuildConfig.FLAVOR} has no topic")
    }

    override fun onTerminate() {
        appUpdateScope.cancel()
        super.onTerminate()
    }

    companion object {
        suspend fun forgetAccount(context: Context) {
            Timber.d("forgetAccount: Starting logout process")

            // Clear DataStore preferences
            Timber.d("forgetAccount: Clearing DataStore preferences")
            val cleared = context.safeDataStoreEdit { settings ->
                settings.remove(InnerTubeCookieKey)
                settings.remove(VisitorDataKey)
                settings.remove(DataSyncIdKey)
                settings.remove(InnerTubeAuthUserKey)
                settings.remove(AccountNameKey)
                settings.remove(AccountEmailKey)
                settings.remove(AccountChannelHandleKey)
                settings.remove(MusicMembershipKey)
            }
            if (!cleared) {
                Timber.e("forgetAccount: Failed to clear DataStore preferences — proceeding with in-memory cleanup only")
            } else {
                Timber.d("forgetAccount: DataStore preferences cleared")
            }

            // Immediately clear YouTube object's auth state
            Timber.d("forgetAccount: Clearing YouTube object auth state")
            YouTube.cookie = null
            YouTube.visitorData = null
            YouTube.dataSyncId = null
            YouTube.authUser = "0"
            Timber.d("forgetAccount: YouTube object auth state cleared")

            // Clear WebView cookies to prevent auto-relogin
            Timber.d("forgetAccount: Clearing WebView CookieManager")
            withContext(Dispatchers.Main) {
                android.webkit.CookieManager.getInstance().apply {
                    removeAllCookies { removed ->
                        Timber.d("forgetAccount: CookieManager.removeAllCookies callback: removed=$removed")
                    }
                    flush()
                }
            }
            Timber.d("forgetAccount: Logout process complete")
        }
    }
}
