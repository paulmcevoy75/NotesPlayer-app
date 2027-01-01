package com.clickwheel.app

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.clickwheel.app.ui.ClickWheelApp
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val vm: AppViewModel by viewModels()

    private val writeLauncher = registerForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) {
        vm.onWritePermission(it.resultCode == RESULT_OK)
    }

    private val deleteLauncher = registerForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) {
        vm.onDeleteResult(it.resultCode == RESULT_OK)
    }

    private val permLauncher = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        vm.onPermission(hasAudioPermission())
    }

    private val folderLauncher = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { vm.onFolderPicked(it) }
    private val pdfLauncher = registerForActivityResult(ActivityResultContracts.OpenDocument()) { vm.onPdfPicked(it) }

    private val backupLauncher = registerForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { vm.onBackupTarget(it) }
    private val restoreLauncher = registerForActivityResult(ActivityResultContracts.OpenDocument()) { vm.onRestoreSource(it) }

    private val micLauncher = registerForActivityResult(ActivityResultContracts.RequestPermission()) { vm.onMicPermission(it) }

    private fun audioPermission() =
        if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_AUDIO else Manifest.permission.READ_EXTERNAL_STORAGE

    private fun hasAudioPermission() =
        ContextCompat.checkSelfPermission(this, audioPermission()) == PackageManager.PERMISSION_GRANTED

    private fun missingVideo() = Build.VERSION.SDK_INT >= 33 &&
        ContextCompat.checkSelfPermission(this, Manifest.permission.READ_MEDIA_VIDEO) != PackageManager.PERMISSION_GRANTED

    private val singlePerm = registerForActivityResult(ActivityResultContracts.RequestPermission()) { vm.onExtraPermission(it) }

    private fun requestPermissions() {
        val perms = mutableListOf(audioPermission())
        if (Build.VERSION.SDK_INT >= 33) {
            perms += Manifest.permission.POST_NOTIFICATIONS
            perms += Manifest.permission.READ_MEDIA_VIDEO
        }
        if (Build.VERSION.SDK_INT <= 29) perms += Manifest.permission.WRITE_EXTERNAL_STORAGE
        permLauncher.launch(perms.toTypedArray())
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { ClickWheelApp(vm) }

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch { vm.writeRequests.collect { writeLauncher.launch(IntentSenderRequest.Builder(it).build()) } }
                launch { vm.deleteRequests.collect { deleteLauncher.launch(IntentSenderRequest.Builder(it).build()) } }
                launch { vm.shareRequests.collect { runCatching { startActivity(it) } } }
                launch { vm.permissionRequests.collect { requestPermissions() } }
                launch { vm.singlePermissionRequests.collect { runCatching { singlePerm.launch(it) } } }
                launch { vm.micRequests.collect { micLauncher.launch(Manifest.permission.RECORD_AUDIO) } }
                launch { vm.backupRequests.collect { runCatching { backupLauncher.launch(it) } } }
                launch { vm.restoreRequests.collect { runCatching { restoreLauncher.launch(arrayOf("application/zip", "application/octet-stream", "*/*")) } } }
                launch { vm.folderRequests.collect { runCatching { folderLauncher.launch(null) } } }
                launch { vm.pdfRequests.collect { runCatching { pdfLauncher.launch(arrayOf("application/pdf")) } } }
                launch { vm.licensesRequests.collect {
                    runCatching {
                        // Opened by name, so this file never has to compile against the library's AppCompat classes
                        startActivity(
                            android.content.Intent().setClassName(
                                this@MainActivity,
                                "com.google.android.gms.oss.licenses.OssLicensesMenuActivity",
                            ),
                        )
                    }
                } }
            }
        }

        // ask for anything missing – including video access for people who installed before videos were added
        if (hasAudioPermission()) vm.onPermission(true)
        if (!hasAudioPermission() || missingVideo()) requestPermissions()
        if (savedInstanceState == null) handleOpen(intent)
    }

    /** Opened from a file manager, a download, an attachment, or shared from another app. */
    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        handleOpen(intent)
    }

    private fun handleOpen(intent: android.content.Intent?) {
        intent ?: return
        if (intent.getBooleanExtra("openRecorder", false)) { vm.openRecorder(); return }
        val uri: android.net.Uri? = when (intent.action) {
            android.content.Intent.ACTION_VIEW -> intent.data
            android.content.Intent.ACTION_SEND ->
                if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(android.content.Intent.EXTRA_STREAM, android.net.Uri::class.java)
                else @Suppress("DEPRECATION") intent.getParcelableExtra(android.content.Intent.EXTRA_STREAM)
            else -> null
        }
        uri ?: return
        if (vm.lockBlocks("Opening other files")) return
        vm.openExternal(uri, intent.type ?: contentResolver.getType(uri))
    }

    /** Leaving with Back from the main menu also closes the app and stops the music. */
    override fun onDestroy() {
        if (isFinishing && !isChangingConfigurations) {
            vm.player()?.run { stop(); clearMediaItems() }
            vm.stopRecordingOnExit()
            stopService(android.content.Intent(this, com.clickwheel.app.player.PlaybackService::class.java))
        }
        super.onDestroy()
    }

    override fun onResume() {
        super.onResume()
        if (hasAudioPermission()) vm.onPermission(true)
        vm.updateOnResume()
    }
}
