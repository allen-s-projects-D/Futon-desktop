package io.github.landwarderer.futon.desktop.source

import java.nio.file.Path
import java.sql.Connection
import java.sql.DriverManager
import java.util.Properties

/** Open a browser cookie database with SQLite's explicit read-only open flag. */
internal fun openSqliteReadOnly(database: Path): Connection {
    Class.forName("org.sqlite.JDBC")
    val properties = Properties().apply {
        setProperty("open_mode", "1")
        setProperty("busy_timeout", "5000")
    }
    return DriverManager.getConnection(
        "jdbc:sqlite:" + database.toAbsolutePath().normalize(),
        properties,
    ).also { connection ->
        connection.createStatement().use { statement ->
            statement.execute("PRAGMA query_only = ON")
        }
    }
}
