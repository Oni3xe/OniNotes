# OniNotes

Android note list. Dark only, on chromekit. Notes stay on the device.

## Install

Download the latest APK from the [GitHub releases page](https://github.com/Oni3xe/OniNotes/releases/latest), then open it on your Android device to install (Android may ask you to allow installs from your browser or file manager).

## Features

- List of notes, newest edit first by default. Each row shows the title (or UNTITLED), a one-line snippet of the body, and the edit time (`yyyy-MM-dd HH:mm`). Pinned notes stay at the top. Sort cycles through edited, created, and title.
- Vault: notes and boards are plain files in a folder you pick (Obsidian-style vault), so Obsidian, Syncthing and other apps read and write the same files. Folders are real directories, shown as a collapsible tree in the NOTES tab (folders first, then notes). Hold a folder for New note / New folder / Rename / Move / Delete; deleting a folder moves its notes and subfolders up one level, never deletes them. Hold a note for Pin / Move / Delete. Pull down (or MORE > Rescan) to pick up outside changes; the app also rescans when it comes back to the front.
- Every file in the vault is in the tree (hidden `.trash/`, `.obsidian/` and temp files are not). Tapping a file opens read mode: folder path, big title with a rule under it to the end of the title text, then the file. Markdown is rendered (headings, bold/italic, lists, task boxes, links, `[[wikilinks]]` resolved by name like Obsidian, highlighted code blocks, quotes, rules; frontmatter hidden; web links open in the browser only when tapped). Other text files are shown raw with syntax colours (kt, java, py, js/ts, html/xml, css, json, yaml, sh, c/cpp, rs, go, sql, ps1); nothing is ever run or rendered as HTML. Binary, non-UTF-8 or over-1 MB files show "can't preview". Dock `[ DELETE ] [ EDIT ] [ BACK ]`; EDIT is the raw editor for any text file (non-markdown files are written back byte for byte apart from the edit, line endings kept), and Save or Back returns to read mode. A `.canvas` in `Boards/` opens as the board; elsewhere it is shown as JSON.
- Create and edit a title and a body. The editor shows a word and character count, a pin toggle, and a move-to-folder action.
- SAVE writes the open note and stays in the editor. BACK leaves at once when nothing changed; with unsaved edits it asks first (KEEP EDITING / DISCARD). A new note that is still blank is discarded.
- Delete asks first. Keep keeps the note.
- Search matches a substring of the title or the body. It ignores case and accents (é matches e). Sharp s (ß) is not treated as ss.
- Boards (Obsidian Canvas style): an infinite pan/zoom grid with note cards (title + snippet, tap opens the note), text, image and link cards. Drag to move, drag the corner to resize, drag an edge handle onto another card to draw an arrow; arrows follow their cards. Delete removes the selected card or arrow. Boards are created, renamed (hold a row) and deleted (asks first) in the BOARDS tab. The first visit seeds a "Test Board" once; deleting it is permanent. Images come from the system photo picker (no storage permission). Links open in your browser; the app itself has no network access.
- Boards v2: task cards (check box, title, optional due date, status todo / doing / done; done cards are dimmed and struck through), groups (labelled frames; drag the label strip to move the group and every card inside it), colour tags on cards and arrows (JSON Canvas presets 1-6; hex colours are drawn and kept), snap to grid (default on), a minimap (tap to jump), and PNG export through the share sheet. Snap and minimap are in VIEW over the board.
- Export all notes as a `.zip` (folder names become directories, unfiled notes sit at the root) or one note as a `.txt`. Both use the system create-document picker, so the app does not need storage permissions.

## Privacy

- Offline. The manifest removes `INTERNET` and `ACCESS_NETWORK_STATE` if a library tries to add them. There is no analytics and no crash reporting.
- Notes are not logged.
- Notes live only in the vault folder the user picked with the system folder picker (a persisted grant for that one tree; no storage permission). App-only state stays private in `filesDir/notes/.oninotes`. Export writes only to a location the user picks in the system document picker.
- `android:allowBackup` is false and `android:fullBackupContent` is false. `data_extraction_rules.xml` excludes every domain from cloud backup and from device transfer, including the notes file and the chromekit theme preferences.

## Storage

The vault is a folder picked on first launch with `ACTION_OPEN_DOCUMENT_TREE` (suggested: `Documents/OniNotes`) and kept with `takePersistableUriPermission`; Settings > VAULT changes it. If the grant goes away the app asks for the folder again; nothing is deleted.

- Notes are `<title>.md` (file-name-safe, collisions become `Title 2.md`, empty titles `Untitled.md`); folders are directories. YAML frontmatter holds `id` (keeps a note the same note across outside renames), `created`, `pinned: true`, and `title` only when the title cannot be the file name. Other frontmatter keys (Obsidian `tags`, `aliases`, plugins) are kept as written. The modified time is the file's.
- The files are the source of truth. The store only remembers what it last read to diff saves and skip unchanged files on rescan. A save never overwrites a file changed outside the app since it was read: the app's version is written as `<title> (conflict).md` and the editor shows the newer file. Deleted notes go to the vault's `.trash/` (Obsidian's trash folder). Renaming a note's title renames its file, and note cards in every board follow it.
- Saves are crash-safe: `java.io` writes a temp file in the same folder and renames it over the file; on the SAF tree (no atomic replace) the new bytes go to a temp, are read back and checked, the temp becomes a verified `-ok` copy, and only then is the file overwritten and checked; a scan finishes or drops leftovers (`.<name>.oninotes-tmp` / `-ok`, hidden from the tree). Case-only renames go through an intermediate name, so they never become `Note (1).md`. All vault reads and writes run on one background thread, in order. Unsaved editor text is kept in the app's private files while the app is in the background and put back (still unsaved) the next time the vault opens, e.g. after a process kill or re-picking the folder.
- First launch after upgrading copies `filesDir/notes/notes.json` into the vault as `.md` files and the old `Boards/` and `attachments/` next to them (note cards pointed at the real `.md` paths). `notes.json` stays as a backup. The copy is safe to rerun: notes already in the vault (by id) and identical boards are skipped, nothing in the vault is overwritten.
- SAF access goes through `DocumentsContract` directly: a rescan is one child query per directory and path lookups are cached, no per-file `findFile`.

Boards are [JSON Canvas 1.0](https://jsoncanvas.org/spec/1.0/) files in the vault: `Boards/<name>.canvas`, picked images in `attachments/`. Note cards are `file` nodes whose `file` is the note's vault-relative `.md` path (so they open in Obsidian) plus an `oninotes-note-id` field that keeps the link when a note is renamed; a card without the id (made in Obsidian) resolves by path, and a card whose file is gone shows MISSING NOTE. Unknown fields and node types (groups, colours, labels) are kept on save. The seed marker (`boards-seeded`) and view options (`boards-settings.json`) are app-private in `filesDir/notes/.oninotes/`, not in the vault.

Task cards are `text` nodes holding one Markdown task line in Obsidian Tasks syntax, so Obsidian shows a checkbox:
`- [ ] title` (todo), `- [/] title` (doing), `- [x] title` (done; `[X]` also reads as done), with an optional due date ` 📅 YYYY-MM-DD` at the end. Any other text stays a text card. Colours: `1` red, `2` orange, `3` yellow, `4` green, `5` cyan, `6` purple, mapped to theme colours (orange is red blended with gold; the kit has no purple, so it is a fixed `#B57BFF`). PNG exports go to `cacheDir/exports/` and are shared through a `FileProvider` (cache only, no storage permission).

## Layout (ChromeKit layout standard v2)

Tabs `NOTES` `BOARDS` `SETTINGS` (`HudNavTabs`, Settings is the full-word far-right tab):

- Main list: header, tabs, search field, a separator list of notes (`HudList` / `HudListRow`, one-line subtitle: edit time, folder, snippet; PIN leading mark, kit ellipsis, scrollbar), and the dock `[ CREATE ] [ MORE ]` (`HudMainDock`). Rows are plain: tap opens the note, long-press opens a small window with Pin/Unpin and Delete (Delete still asks first). MORE is the kit More menu (`HudMoreItem`): New folder, Sort, Export all, Rescan. The list is the vault tree (`[+]`/`[-]` folder rows, indented); while searching it is a flat list of matches with their folder.
- Editor: `HudForm` (FOLDER, TITLE, NOTE: in-window PIN / MOVE / EXPORT, BODY: a multi-line `HudTextField`, the page scrolls; label top-aligned with `HudFormRow(labelTop = true)`), and `HudEditDock`: `[ DELETE ] [ SAVE ] [ BACK ]` (`[ SAVE ] [ BACK ]` for a note never saved). Back goes through `HudBackGuard`; the system back uses the same guard.
- Boards tab: a separator list of boards and `[ CREATE ] [ MORE ]`. A board is a detail screen: `[ DELETE ] [ ADD ] [ BACK ]`. Card look is one composable, `BoardCardFrame` (`ui/BoardCardFrame.kt`, knobs in `BoardCardStyle`).
- Settings tab: `ChromekitSettingsContent` (THEME first) plus the Buttons section; a tab page, no dock. There is no separate Customization screen.
- Windows (folders, move, delete, folder name) use kit panels, separator lists and `HudWindowButtonRow`. There is no Cancel; Keep / Close dismiss.

## Chromekit

The UI kit is a git submodule at `chromekit/`, pinned to commit `8015533` (tag `v1.6.0`). Do not edit it from this repo. Tokens are chromekit 1.2.

```sh
git clone --recurse-submodules https://github.com/Oni3xe/OniNotes.git
```

Tokens for this app are generated and committed:

```sh
python3 chromekit/tools/gen_tokens.py --config chromekit.json --root .
python3 chromekit/tools/gen_tokens.py --config chromekit.json --root . --check
python3 chromekit/tools/check_standard.py --config chromekit.json --root .
```

`chromekit.version` is the tokens version. Colours, type and shapes come from the kit. The screen uses a single kit window (`HudWindow` / `hudScreenFrame`) and the kit glass background. Buttons and panels use the kit chamfer (top-start and bottom-end cuts).

Launcher theme sync uses the kit's client. `MainActivity` calls `ChromekitThemeState.get(context, allowDebug = BuildConfig.DEBUG)` before Compose. Debug builds can trust a debug-signed launcher. A release build stays on the local theme while the release cert pin is still the placeholder. A trusted share applies theme, glass, shadow, blur style and background only. The backdrop follows the launcher wallpaper (including a DEFAULT share that carries a wallpaper URI), is drawn edge to edge behind transparent system bars via `HudWindow(backdrop = …)`, and the chamfered frame keeps the glass tint inside the cut. Glitch stays on the launcher.

The bundled fonts (Rajdhani, JetBrains Mono) ship inside the chromekit submodule under the SIL Open Font License 1.1. OniNotes is free software under the GNU General Public License v3.0.

## Build

JDK 21, Android SDK platform 37 and build-tools 36.0.0.

```sh
./gradlew clean assembleDebug lintDebug testDebugUnitTest
```

The debug APK is `app/build/outputs/apk/debug/`.

## License

OniNotes is free software under the [GNU General Public License v3.0](LICENSE).
