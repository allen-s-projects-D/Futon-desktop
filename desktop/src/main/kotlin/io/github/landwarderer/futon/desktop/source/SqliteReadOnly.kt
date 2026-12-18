package io.github.landwarderer.futon.desktop.source

import java.nio.file.Path

/** Produces an SQLite URI that opens the browser profile database strictly read-only. */
internal fun sqliteReadOnlyJdbcUrl(database: Path): String {
    val fileUri = database.toAbsolutePath().normalize().toUri().toString()
        .replaceFirst("file:///", "file:/")
    return "jdbc:sqlite:$fileUri?mode=ro"
}
