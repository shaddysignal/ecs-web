package io.ecsweb.examples.todo

import java.sql.Connection
import java.sql.DriverManager
import java.sql.ResultSet
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable

@Serializable
data class Todo(val id: Long, val title: String, val done: Boolean)

/**
 * Plain JDBC against embedded SQLite. Audit note (F-T3): the framework has
 * no connection/transaction story — a single connection guarded by a Mutex
 * is what a stranger ends up writing, and every JDBC call must remember its
 * own `Dispatchers.IO` hop.
 */
class TodoRepository(url: String = "jdbc:sqlite::memory:") : AutoCloseable {

    private val connection: Connection = DriverManager.getConnection(url)
    private val mutex = Mutex()

    init {
        connection.createStatement().use {
            it.executeUpdate(
                "CREATE TABLE IF NOT EXISTS todos(" +
                    "id INTEGER PRIMARY KEY AUTOINCREMENT, " +
                    "title TEXT NOT NULL, done INTEGER NOT NULL DEFAULT 0)",
            )
        }
    }

    suspend fun list(): List<Todo> = withDb { conn ->
        conn.createStatement().use { statement ->
            statement.executeQuery("SELECT id, title, done FROM todos ORDER BY id").use { rs ->
                buildList { while (rs.next()) add(rs.toTodo()) }
            }
        }
    }

    suspend fun create(title: String): Todo = withDb { conn ->
        conn.prepareStatement("INSERT INTO todos(title) VALUES(?) RETURNING id, title, done").use { st ->
            st.setString(1, title)
            st.executeQuery().use { rs ->
                rs.next()
                rs.toTodo()
            }
        }
    }

    suspend fun find(id: Long): Todo? = withDb { conn ->
        conn.prepareStatement("SELECT id, title, done FROM todos WHERE id = ?").use { st ->
            st.setLong(1, id)
            st.executeQuery().use { rs -> if (rs.next()) rs.toTodo() else null }
        }
    }

    suspend fun setDone(id: Long, done: Boolean): Todo? = withDb { conn ->
        conn.prepareStatement("UPDATE todos SET done = ? WHERE id = ?").use { st ->
            st.setInt(1, if (done) 1 else 0)
            st.setLong(2, id)
            st.executeUpdate()
        }
        null
    } ?: find(id)

    suspend fun delete(id: Long): Boolean = withDb { conn ->
        conn.prepareStatement("DELETE FROM todos WHERE id = ?").use { st ->
            st.setLong(1, id)
            st.executeUpdate() > 0
        }
    }

    override fun close() {
        connection.close()
    }

    private suspend fun <T> withDb(block: (Connection) -> T): T =
        mutex.withLock { withContext(Dispatchers.IO) { block(connection) } }

    private fun ResultSet.toTodo() = Todo(getLong("id"), getString("title"), getInt("done") != 0)
}
