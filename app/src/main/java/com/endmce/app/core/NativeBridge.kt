package com.endmce.app.core

/**
 * Thin JNI binding to the Rust editor core (libendmce.so).
 *
 * Every function can throw a Java exception (IOException / IllegalArgumentException /
 * IllegalStateException) with a user-readable message; callers catch it and surface
 * the message in the UI instead of crashing.
 */
object NativeBridge {
    init {
        System.loadLibrary("endmce")
    }

    external fun nativeVersion(): String

    // lifecycle
    external fun nativeOpenFile(path: String): Long
    external fun nativeNewDoc(text: String, title: String): Long
    external fun nativeCloseDoc(id: Long): Boolean
    external fun nativeSaveDoc(id: Long): Boolean
    external fun nativeSaveDocAs(id: Long, path: String): Boolean
    external fun nativeRelocateDoc(id: Long, path: String): Boolean

    // metadata
    external fun nativeDocTitle(id: Long): String
    external fun nativeDocPath(id: Long): String
    external fun nativeDocLanguage(id: Long): String
    external fun nativeDocLanguageName(id: Long): String
    external fun nativeDocEncoding(id: Long): String
    external fun nativeDocEol(id: Long): String
    external fun nativeDocLineCount(id: Long): Int
    external fun nativeDocMaxLineCells(id: Long, tabSpaces: Int): Int
    external fun nativeDocCharCount(id: Long): Int
    external fun nativeDocRevision(id: Long): Long
    external fun nativeDocDirty(id: Long): Boolean
    external fun nativeDocCanUndo(id: Long): Boolean
    external fun nativeDocCanRedo(id: Long): Boolean
    external fun nativeDocCursor(id: Long): Int

    // content
    external fun nativeGetLines(id: Long, first: Int, count: Int): String
    external fun nativeGetTokens(id: Long, first: Int, count: Int): IntArray
    external fun nativeLineStarts(id: Long, first: Int, count: Int): IntArray
    external fun nativeGetText(id: Long, start: Int, end: Int): String

    // editing
    external fun nativeInsert(id: Long, pos: Int, text: String): Int
    external fun nativeDelete(id: Long, start: Int, end: Int): Int
    external fun nativeReplace(id: Long, start: Int, end: Int, text: String): Int
    external fun nativeReplaceAll(id: Long, query: String, replacement: String, caseSensitive: Boolean): Int
    external fun nativeUndo(id: Long): Int
    external fun nativeRedo(id: Long): Int
    external fun nativeSetCursor(id: Long, pos: Int): Int
    external fun nativeBreakUndoGroup(id: Long): Boolean
    external fun nativePosToLineCol(id: Long, pos: Int): IntArray
    external fun nativeLineColToPos(id: Long, line: Int, col: Int): Int

    // language
    external fun nativeSetLanguage(id: Long, lang: String): Boolean
    external fun nativeLanguageList(): String

    // search
    external fun nativeSearchAll(id: Long, query: String, caseSensitive: Boolean, limit: Int): IntArray
    external fun nativeFindNext(id: Long, query: String, from: Int, caseSensitive: Boolean, forward: Boolean): IntArray
}
