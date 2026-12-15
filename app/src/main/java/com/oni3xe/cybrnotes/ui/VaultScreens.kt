package com.oni3xe.cybrnotes.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import com.oni3xe.chromekit.HudDockAction
import com.oni3xe.chromekit.HudMainDock
import com.oni3xe.chromekit.HudMoreItem
import com.oni3xe.chromekit.HudRowButton
import com.oni3xe.chromekit.HudWindowButtonRow
import com.oni3xe.chromekit.theme.ChromekitSection
import com.oni3xe.chromekit.theme.CybrTheme
import com.oni3xe.cybrnotes.vault.VaultState
import kotlinx.coroutines.launch

/** What the notes screens need from the vault: where it is, change it, rescan it, note file paths. */
data class VaultUi(
    val label: String,
    val onChange: () -> Unit,
    val onRescan: suspend () -> Unit,
    val notePaths: () -> Map<String, String>,
)

/** The whole app: the vault picker until a vault is open, then the notes/boards/settings tabs. */
@Composable
fun NotesApp(state: VaultState, onPick: () -> Unit, onRescan: suspend () -> Unit) {
    when (state) {
        is VaultState.Ready -> key(state.store) {
            NotesRoot(state.notes, state.boards, VaultUi(state.label, onPick, onRescan, state.store::notePaths))
        }
        is VaultState.NeedsPick -> NotesChrome { VaultPickScreen(state, onPick) }
        VaultState.Opening -> NotesChrome { VaultPickScreen(null, onPick) }
    }
}

/**
 * First launch (and lost access): pick the vault folder with the system picker. Nothing else is
 * reachable until a folder is picked, so no note is ever written anywhere else.
 */
@Composable
fun VaultPickScreen(state: VaultState.NeedsPick?, onPick: () -> Unit) {
    val t = CybrTheme.tokens
    val opening = state == null
    NotesFrame(
        title = "// CYBR NOTES",
        status = if (opening) "OPENING" else "VAULT",
        dock = {
            HudMainDock(
                primary = HudDockAction("Pick", t.colors.green, { if (!opening) onPick() }, contentDescription = "Pick vault folder"),
                moreItems = listOf(HudMoreItem("Pick folder", { if (!opening) onPick() }, contentDescription = "Pick vault folder")),
                windowInsets = NoDockInsets,
            )
        },
    ) {
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = t.spacing.gutter, vertical = t.spacing.l),
            verticalArrangement = Arrangement.spacedBy(t.spacing.m),
        ) {
            if (opening) {
                Text("// OPENING VAULT", style = t.type.title, color = t.colors.cyan)
                return@Column
            }
            state.error?.let { NotesError(it) {} }
            if (state.lost != null) {
                Text("// VAULT ACCESS LOST", style = t.type.title, color = t.colors.error)
                Text(state.lost.uppercase(), style = t.type.label, color = t.colors.cyan)
                Text(
                    "The app can no longer open this folder (the permission was removed or the folder moved). " +
                        "Nothing was deleted: pick the same folder again, or another one.",
                    style = t.type.body,
                    color = t.colors.text,
                )
            } else {
                Text("// PICK A VAULT FOLDER", style = t.type.title, color = t.colors.red)
                Text(
                    "Notes are saved as .md files and boards as .canvas files in a folder you choose, " +
                        "so Obsidian, Syncthing and other apps can open the same folder.",
                    style = t.type.body,
                    color = t.colors.text,
                )
                Text("SUGGESTED: DOCUMENTS/ONINOTES (CREATE IT IN THE PICKER)", style = t.type.caption, color = t.colors.cyan)
            }
            if (state.legacyNotes > 0 || state.legacyBoards > 0) {
                Text(
                    "YOUR ${plural(state.legacyNotes, "NOTE")} AND ${plural(state.legacyBoards, "BOARD")} ARE COPIED INTO IT AS FILES. " +
                        "THE OLD NOTES.JSON STAYS IN APP STORAGE AS A BACKUP.",
                    style = t.type.caption,
                    color = t.colors.gold,
                )
            }
            Text("ONLY THIS FOLDER IS SHARED WITH THE APP. NO STORAGE PERMISSION.", style = t.type.caption, color = t.colors.textMuted)
            HudWindowButtonRow(listOf(HudRowButton("Pick folder", contentDescription = "Pick vault folder", onClick = onPick)))
        }
    }
}

/** Settings > VAULT: where the files are, change folder, rescan. */
@Composable
fun VaultSection(vault: VaultUi) {
    val t = CybrTheme.tokens
    val scope = rememberCoroutineScope()
    ChromekitSection("Vault") {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(t.spacing.m)) {
            Text("FOLDER", style = t.type.caption, color = t.colors.textMuted)
            Text(vault.label, style = t.type.label, color = t.colors.cyan, maxLines = 2)
            Text("Notes are .md files (folders are directories), boards are .canvas files in Boards/.", style = t.type.caption, color = t.colors.textMuted)
            HudWindowButtonRow(
                listOf(
                    HudRowButton("Change", contentDescription = "Change vault folder", onClick = vault.onChange),
                    HudRowButton("Rescan", contentDescription = "Rescan vault") { scope.launch { vault.onRescan() } },
                ),
                Modifier.fillMaxWidth(),
            )
        }
    }
}

internal fun plural(n: Int, word: String) = if (n == 1) "1 $word" else "$n ${word}S"
