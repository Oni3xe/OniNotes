package com.oni3xe.cybrnotes.data

/** The notes document. Implementations keep it in app-private storage and nowhere else. */
interface NoteRepository {
    /** Stored folders and notes, in the order they were saved. A missing file is an empty document. */
    fun load(): NotesDocument

    /** Replaces the stored document. */
    fun save(document: NotesDocument)
}
