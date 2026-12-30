package com.clickwheel.app

import android.content.Intent
import android.net.Uri
import androidx.lifecycle.viewModelScope
import com.clickwheel.app.data.Tips
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/*
 * "Leave a tip": a small card under the list, only just after something finished well (tags saved, a recording saved,
 * the music played to its end), never at startup and never while music plays. It only opens the browser: the app
 * handles no money, and a tip unlocks nothing (Google Play's rule for tips outside its own payments).
 */

internal fun AppViewModel.tipMoment() {
    if (!g.tips.due()) return
    viewModelScope.launch {
        delay(3000) // after the "saved" message, and only if the next album didn't start
        if (!playerState.value.isPlaying && !g.recorder.isActive) tipCard.value = true
    }
}

fun AppViewModel.tipLater() { g.tips.later(); tipCard.value = false }
fun AppViewModel.tipsOff() = g.tips.off()

fun AppViewModel.leaveTip(amount: Int?) {
    tipsOff(); tipCard.value = false
    shareRequests.tryEmit(Intent(Intent.ACTION_VIEW, Uri.parse(Tips.link(amount))))
}

/** Settings › Interface & About › Support NotesPlayer: always there. */
internal fun AppViewModel.supportMenu() {
    showMenu("Support NotesPlayer", listOf(MenuItem("NotesPlayer is free", "made by one guitar maker · nothing is locked, tip or no tip", chevron = false)) +
        Tips.AMOUNTS.map { n -> MenuItem("Leave a Tip: $$n", "opens PayPal in your browser", chevron = false) { closeMenus(); leaveTip(n) } } +
        MenuItem("Another Amount", "opens PayPal in your browser", chevron = false) { closeMenus(); leaveTip(null) })
}
