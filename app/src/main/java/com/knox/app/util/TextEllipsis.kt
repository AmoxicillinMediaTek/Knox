package com.knox.app.util

/**
 * Shortens a path-like string from the front, keeping the end that matters
 * (the file name). Shared by the file viewer, the IDE breadcrumb and the Git
 * tab so every list shows the same truncation.
 */
fun startEllipsis(value: String, max: Int): String =
    if (value.length <= max) value else "…" + value.takeLast(max - 1)
