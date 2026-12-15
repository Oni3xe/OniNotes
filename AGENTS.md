# AGENTS.md

Notes for anyone (human or agent) changing OniNotes.

## Hard rules

- Work only on `main` and `edge`; commit directly to `edge`. No feature branches and no feature PRs. Never push to `main`. Never force-push.
- The only PR is `edge` → `main`, opened only when Oni3xe asks for it. It is merged with a merge commit, then `edge` is fast-forwarded to `main`. Issues close at that merge.
- No secrets in the repo: no tokens, keystores, passwords, or note text.
- Refer to the owner as Oni3xe.
- Local only. Do not add the INTERNET permission, analytics, crash reporting, or any network SDK. The manifest strips INTERNET and ACCESS_NETWORK_STATE if a library merges them.
- Do not log note titles or bodies. `android:allowBackup` stays false, `android:fullBackupContent` stays false, and `data_extraction_rules.xml` keeps excluding every domain.
- UI is chromekit (`chromekit.version`, submodule pinned to a commit). Dark only. Colours come from chromekit tokens. Fonts come from the `:chromekit` module (Rajdhani, JetBrains Mono). The screen frame is a single `HudWindow` (edge-to-edge backdrop, inset `hudScreenFrame`, glass tint inside the cut). Panels use the kit panel cut. No pills, FABs, or rounded cards.
- chromekit (submodule at `chromekit/`) is pinned to a commit; never edit files inside it here. Kit changes go to Oni3xe/cybr-chromekit as their own PR, then the pin moves.
- Launcher sync uses `ChromekitThemeState.get(context, allowDebug = BuildConfig.DEBUG)` before Compose reads the theme. The cert pin is the kit's placeholder, so a release build fails closed.

## Architecture

Kotlin, Jetpack Compose. No DI framework, no navigation library, no Room.

- `vault/`: the file-backed vault. `VaultFs` is the file layer (`SafVaultFs` on the picked SAF tree via `DocumentsContract`; `JavaVaultFs` on a plain dir for tests and the old data). `VaultNoteStore` maps notes/folders to `.md` files and directories (frontmatter in `Markdown.kt`), `VaultMigration` copies the pre-vault data once, `VaultHost` owns the picked URI, permission checks and the models.
- Vault IO: `SafeWrite` (temp -> verify -> `-ok` copy -> overwrite -> verify; `recover` on scan; case-only renames), `FileFormat` (text vs binary, CRLF), `BackgroundIo` (`data/IoQueue`: one thread; tests use `IoQueue.Direct`), `DraftCache` (unsaved editor text across pause/kill/re-pick). The models never touch the store on the main thread.
- `viewer/`: `Highlight` (own small lexer, no dependency), `Md` (markdown blocks/inline) and `WikiLinks`; `ui/ViewerScreen.kt` draws read mode.
- `data/FileNoteStore.kt`: the pre-vault JSON store (`filesDir/notes/notes.json`), now only read by the migration; the file stays as a backup.
- `vault/ScanIndex.kt` + `vault/Parallel.kt`: opening the vault reads files in parallel and remembers the last scan in `filesDir/notes/.oninotes/index-*.bin` (an entry is used only while the file's modified time and size match), so a big vault opens in one folder listing plus the few files that changed.
- `data/NoteSearch.kt`: substring match, case and accent insensitive.
- `data/NoteExport.kt`: zip/txt export layout and filename sanitization (SAF streams are opened in the UI).
- `ui/NotesViewModel.kt`: list, edit, folders, pin, sort, explicit save, discard on Back (after the kit's confirmation), delete confirmation.
- Layout follows ChromeKit layout standard v2 (`chromekit/docs/LAYOUT-V2.md`): dock via `HudMainDock` / `HudEditDock` only, tabs NOTES / BOARDS / SETTINGS via `HudNavTabs` (Settings is the kit tab, no SET dock button), board card styling only in `BoardCardFrame`, lists via `HudList`, in-window buttons via `HudWindowButton(Row)`, no Cancel. `LayoutV2SourceTest` and `LayoutV2ScreensTest` guard it.
- `ui/chromekit/Tokens.kt`: generated from chromekit (`python3 chromekit/tools/gen_tokens.py`). Screens use `com.oni3xe.chromekit` and `CybrTheme.tokens`.

## Tests

`./gradlew clean assembleDebug lintDebug testDebugUnitTest` with JDK 21. Also `python3 chromekit/tools/gen_tokens.py --config chromekit.json --root . --check` and `python3 chromekit/tools/check_standard.py --config chromekit.json --root .`.
