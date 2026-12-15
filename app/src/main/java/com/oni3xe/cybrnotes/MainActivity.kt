package com.oni3xe.cybrnotes

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import com.oni3xe.chromekit.theme.ChromekitThemeState
import com.oni3xe.cybrnotes.ui.NotesApp
import com.oni3xe.cybrnotes.vault.VaultHost

class MainActivity : ComponentActivity() {
    private val vault: VaultHost by viewModels()

    // The vault folder: system picker (SAF), persisted read/write grant for that tree only.
    private val pickTree = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri -> vault.onPicked(uri) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Backdrop runs edge to edge behind transparent bars with light icons; the frame keeps insets.
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        // Before any Compose read. Debug builds may trust the box debug launcher cert; release stays fail-closed.
        ChromekitThemeState.get(applicationContext, allowDebug = BuildConfig.DEBUG || BuildConfig.TRUST_BOX_SIGNED_LAUNCHER)
        vault.start()
        setContent {
            NotesApp(
                state = vault.state,
                onPick = { runCatching { pickTree.launch(vault.pickerStart()) } },
                onRescan = vault::rescan,
            )
        }
    }

    override fun onPause() {
        vault.onPause()
        super.onPause()
    }

    override fun onResume() {
        super.onResume()
        // Pick up edits made by Obsidian, Syncthing or another app while we were away.
        vault.onResume()
    }
}
