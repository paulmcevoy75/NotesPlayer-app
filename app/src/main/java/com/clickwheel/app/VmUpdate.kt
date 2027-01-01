package com.clickwheel.app

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.core.content.FileProvider
import androidx.lifecycle.viewModelScope
import com.clickwheel.app.data.Release
import com.clickwheel.app.data.UpdateState
import com.clickwheel.app.data.Updater
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File
import java.io.IOException

/*
 * Updating from inside the app, for the copy people install from GitHub (BuildConfig.SELF_UPDATE). It looks once a
 * day, says so once for each new version, and nothing is downloaded until Update is pressed. Android's installer
 * always asks too.
 */

private const val DAY = 86_400_000L

private fun AppViewModel.found(): Release? = when (val u = update.value) {
    is UpdateState.Found -> u.r
    is UpdateState.Loading -> u.r
    else -> null
}

/** Called each time the app comes to the front. */
fun AppViewModel.updateOnResume() {
    if (!BuildConfig.SELF_UPDATE) return
    // back from Android's "allow from this source" page
    updateFile?.let { f -> updateFile = null; if (app.packageManager.canRequestPackageInstalls()) { install(f); return } }
    val last = prefs.updateChecked.value.toLongOrNull() ?: 0L
    val now = System.currentTimeMillis()
    if (prefs.updateCheck.value && (now - last > DAY || last > now)) checkForUpdate(asked = false)
}

/** [asked]: the person pressed Check for Updates, so say what came of it. */
internal fun AppViewModel.checkForUpdate(asked: Boolean) {
    if (update.value is UpdateState.Checking || update.value is UpdateState.Loading) return
    val before = update.value
    update.value = UpdateState.Checking
    viewModelScope.launch {
        if (!asked) delay(4000) // the library comes first
        try {
            val r = g.updater.latest()
            prefs.updateChecked.set(System.currentTimeMillis().toString())
            if (r == null || !Updater.newer(r.version, BuildConfig.VERSION_NAME)) {
                update.value = UpdateState.None
                g.updater.tidy()
                if (asked) toast("You have the newest version, ${BuildConfig.VERSION_NAME}")
                return@launch
            }
            update.value = UpdateState.Found(r)
            when {
                asked -> offerUpdate()
                prefs.updateTold.value != r.version -> {
                    prefs.updateTold.set(r.version)
                    // once for each version; after that it waits on the main menu
                    if (!playerState.value.isPlaying && !g.recorder.isActive) offerUpdate() else toast("NotesPlayer ${r.version} is out – see the main menu")
                }
            }
        } catch (e: CancellationException) { throw e } catch (e: IOException) {
            update.value = before
            if (asked) toast("Couldn't reach GitHub – try again later")
        }
    }
}

internal fun AppViewModel.offerUpdate() {
    val r = found() ?: return
    showMenu("NotesPlayer ${r.version} Is Out", listOf(
        MenuItem("Update Now", "${r.size / 1_000_000} MB · your music, playlists and settings stay as they are", chevron = false) { closeMenus(); startUpdate() },
        MenuItem("What's New", "opens the GitHub page", chevron = false) {
            shareRequests.tryEmit(Intent(Intent.ACTION_VIEW, Uri.parse("$CONTACT/releases/latest")))
        },
        MenuItem("Later", "it stays on the main menu", chevron = false) { closeMenus() },
    ))
}

private fun AppViewModel.startUpdate() {
    val r = (update.value as? UpdateState.Found)?.r ?: return
    update.value = UpdateState.Loading(r, 0f)
    toast("Downloading NotesPlayer ${r.version}…")
    viewModelScope.launch {
        try {
            val f = g.updater.download(r) { p -> update.value = UpdateState.Loading(r, p) }
            update.value = UpdateState.Found(r)
            if (app.packageManager.canRequestPackageInstalls()) install(f)
            else {
                updateFile = f
                toast("Turn on “Allow from this source”, then come back")
                delay(1500)
                shareRequests.tryEmit(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${app.packageName}")))
            }
        } catch (e: CancellationException) { throw e } catch (e: IOException) {
            update.value = UpdateState.Found(r)
            toast("The download didn't finish – try again")
        }
    }
}

/** Opens Android's installer, which asks before anything changes. */
private fun AppViewModel.install(f: File) {
    if (!f.exists()) return
    if (g.recorder.isActive) { toast("Finish recording first, then press Update again"); return }
    val uri = FileProvider.getUriForFile(app, app.packageName + ".share", f)
    shareRequests.tryEmit(Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
}

/** On the main menu while there's an update. */
internal fun AppViewModel.updateRow(): MenuItem? = when (val u = update.value) {
    is UpdateState.Found -> MenuItem("Update NotesPlayer", "${u.r.version} is out") { offerUpdate() }
    is UpdateState.Loading -> MenuItem("Updating NotesPlayer…", "${(u.part * 100).toInt()}% downloaded", chevron = false, progress = u.part)
    else -> null
}

/** Settings › Interface & About. */
internal fun AppViewModel.updateSettings(): List<MenuItem> = if (!BuildConfig.SELF_UPDATE) emptyList() else listOf(
    updateRow() ?: MenuItem("Check for Updates", if (update.value is UpdateState.Checking) "looking…" else "from NotesPlayer's GitHub page", chevron = false) { checkForUpdate(asked = true) },
    MenuItem("Look for Updates by Itself", if (prefs.updateCheck.value) "On – once a day" else "Off", chevron = false) { prefs.updateCheck.toggle() },
)
