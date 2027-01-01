package com.clickwheel.app

import android.app.Application
import com.clickwheel.app.data.InfoStore
import com.clickwheel.app.data.MusicLibrary
import com.clickwheel.app.data.Playlists
import com.clickwheel.app.data.Prefs
import com.clickwheel.app.data.VideoLibrary
import com.clickwheel.app.meta.AcoustId
import com.clickwheel.app.meta.AndroidArtwork
import com.clickwheel.app.meta.AudioFingerprinter
import com.clickwheel.app.meta.Discogs
import com.clickwheel.app.meta.Enricher
import com.clickwheel.app.meta.Http
import com.clickwheel.app.meta.MusicBrainz
import com.clickwheel.app.meta.TagWriter
import com.clickwheel.app.meta.Wikipedia
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import org.jaudiotagger.tag.TagOptionSingleton
import java.io.File
import java.util.logging.Level
import java.util.logging.Logger

/**
 * MusicBrainz asks every app to identify itself with a contact address.
 * Put your own project URL or email here if you build your own version.
 */
const val CONTACT = "https://github.com/paulmcevoy75/NotesPlayer-app"

/**
 * Optional: an AcoustID application key, so you don't have to type it on the phone.
 * Get one free at https://acoustid.org/new-application (or enter it in the app's Settings).
 */
const val ACOUSTID_KEY = ""

data class WorkState(
    val running: Boolean = false,
    val title: String = "",
    val detail: String = "",
    val done: Int = 0,
    val total: Int = 0,
    /** Progress through the current folder, 0..1, or -1 when unknown. */
    val sub: Float = -1f,
    /** When the current step started (for "· 12 s"). */
    val since: Long = System.currentTimeMillis(),
    /** The last few steps, newest first. */
    val recent: List<String> = emptyList(),
    /** Bumped every second while running so the timer redraws. */
    val tick: Int = 0,
)

/** App-wide singletons. Long jobs live here so they survive screen changes. */
class Graph(app: Application) {
    val prefs = Prefs(app)
    val http = Http("NotesPlayer/${BuildConfig.VERSION_NAME} ( $CONTACT )")
    val updater = com.clickwheel.app.data.Updater(app, "NotesPlayer/${BuildConfig.VERSION_NAME} ( $CONTACT )")
    val mb = MusicBrainz(http, File(app.cacheDir, "mb"))
    val itunes = com.clickwheel.app.meta.ITunes(http)
    val wiki = Wikipedia(http)
    val discogs = Discogs(http) { prefs.discogsToken.value }
    val enricher = Enricher(mb, wiki, discogs)
    val acoustId = AcoustId(http) { prefs.acoustIdKey.value.ifBlank { ACOUSTID_KEY } }
    val fingerprinter = AudioFingerprinter(app)
    val artwork = AndroidArtwork(app, http)
    val store = InfoStore(app)
    val notesFinder = com.clickwheel.app.meta.NotesFinder(mb, enricher)
    val onlineNotes = com.clickwheel.app.data.NotesStore(File(app.filesDir, "online_notes"))
    val library = MusicLibrary(app)
    val tagWriter = TagWriter(app)
    val videos = VideoLibrary(app, http)
    val playlists = Playlists(app)
    val youtube = com.clickwheel.app.meta.YouTube(http::get, { prefs.youtubeKey.value },
        { prefs.youtubePaused.value.toLongOrNull() ?: 0L }, { prefs.youtubePaused.set(it.toString()) })
    /** When the small "leave a tip" card may show. */
    val tips = com.clickwheel.app.data.Tips(app)
    val pdfNotes = com.clickwheel.app.data.PdfNotes(app)
    /** History, play counts, album progress dots, where long tracks were stopped. */
    val listening = com.clickwheel.app.data.Listening(app)
    /** Spoken notes on songs (Annotate). */
    val annotations = com.clickwheel.app.data.Annotations(app)
    /** Slow-downer section markers (A, B, C…). */
    val sections = com.clickwheel.app.data.Sections(app)
    /** PDFs attached to artists and albums. */
    val pdfs = com.clickwheel.app.data.AttachedPdfs(app)
    /** set by the view model once it knows which .mp4s are really songs */
    @Volatile var stillVideos: Set<Long> = emptySet()
    init {
        library.extraFolders = { prefs.extraFolders.value }
        library.stillVideos = { stillVideos }
    }
    val recorder = com.clickwheel.app.rec.Recorder(app)
    val transcriber = com.clickwheel.app.rec.Transcriber(app) { prefs.language.value }
    val saver = com.clickwheel.app.rec.TakeSaver(app, transcriber) { prefs.recPolish.value }

    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val work = MutableStateFlow(WorkState())
    var job: Job? = null
}

class App : Application() {
    lateinit var graph: Graph
        private set
    /** The file-number check couldn't run yet (no permission): do it once permission is given. */
    var remapPending = false

    /** Starts the app afresh (after restoring a backup, or after songs were renumbered). */
    fun restart() {
        val i = packageManager.getLaunchIntentForPackage(packageName)?.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_ACTIVITY_CLEAR_TASK)
        if (i != null) startActivity(i)
        android.os.Process.killProcess(android.os.Process.myPid())
    }

    override fun onCreate() {
        super.onCreate()
        // If the app ever crashes, keep what happened so Settings › Last Crash can show it next time.
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, e ->
            runCatching {
                File(filesDir, "last_crash.txt").writeText(
                    "NotesPlayer ${BuildConfig.VERSION_NAME} (build ${BuildConfig.VERSION_CODE}) · " +
                        java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.US).format(java.util.Date()) + "\n" +
                        android.util.Log.getStackTraceString(e)
                )
            }
            previous?.uncaughtException(thread, e)
        }
        // songs keep everything NotesPlayer knows about them even if Android has renumbered the files
        // (a new phone, a reinstall, a restored backup) – done before anything reads the data
        val canRead = androidx.core.content.ContextCompat.checkSelfPermission(this,
            if (android.os.Build.VERSION.SDK_INT >= 33) android.Manifest.permission.READ_MEDIA_AUDIO else android.Manifest.permission.READ_EXTERNAL_STORAGE
        ) == android.content.pm.PackageManager.PERMISSION_GRANTED
        if (canRead) runCatching { com.clickwheel.app.data.IdRemap.run(this) } else remapPending = true
        TagOptionSingleton.getInstance().setAndroid(true)
        Logger.getLogger("org.jaudiotagger").level = Level.OFF
        graph = Graph(this)
    }
}
