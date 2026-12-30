package app.intercomm

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Upsert
import java.util.UUID
import kotlinx.coroutines.flow.Flow
import org.json.JSONObject

/** A chat is "group:<group id>" or "crew:<the other person's id>", as on the server. */
@Entity(tableName = "messages", indices = [Index("chat"), Index("seq")])
data class Message(
    /** Chosen by the sending phone, so that sending twice can't duplicate a message. */
    @PrimaryKey val id: String,
    /** The server's number for it. Null until it is delivered. */
    val seq: Long?,
    val chat: String,
    val sender: String,
    val text: String,
    val at: Long,
    /** Why the server refused it. */
    val error: String? = null,
) {
    companion object {
        fun new(chat: String, sender: String, text: String) =
            Message(UUID.randomUUID().toString(), null, chat, sender, text, System.currentTimeMillis())

        fun parse(json: JSONObject) = Message(
            json.getString("id"), json.getLong("seq"), json.getString("chat"), json.getString("sender"),
            json.getString("text"), json.getLong("sentAt"),
        )
    }
}

@Entity(tableName = "read_marks")
data class ReadMark(@PrimaryKey val chat: String, val seq: Long)

data class Unread(val chat: String, val count: Int)

@Dao
interface MessageDao {
    /** Oldest first, with messages that are still waiting at the end. */
    @Query("SELECT * FROM messages WHERE chat = :chat ORDER BY seq IS NULL, seq, at, rowid")
    fun inChat(chat: String): Flow<List<Message>>

    /** The last message of every chat, in the order of [inChat]. */
    @Query(
        "SELECT * FROM messages WHERE rowid IN (SELECT (SELECT m.rowid FROM messages m WHERE m.chat = c.chat " +
            "ORDER BY m.seq IS NULL DESC, m.seq DESC, m.at DESC, m.rowid DESC LIMIT 1) " +
            "FROM (SELECT DISTINCT chat FROM messages) c)",
    )
    fun last(): Flow<List<Message>>

    @Query("SELECT * FROM messages WHERE seq IS NULL AND error IS NULL ORDER BY at, rowid")
    fun unsent(): Flow<List<Message>>

    @Query("SELECT COALESCE(MAX(seq), 0) FROM messages")
    suspend fun lastSeq(): Long

    @Query("SELECT id FROM messages WHERE seq IS NOT NULL AND id IN (:ids)")
    suspend fun alreadyHave(ids: List<String>): List<String>

    @Upsert
    suspend fun save(messages: List<Message>)

    @Query("UPDATE messages SET error = :error WHERE id = :id AND seq IS NULL")
    suspend fun refuse(id: String, error: String)

    @Query("SELECT * FROM read_marks WHERE seq > 0")
    fun readMarks(): Flow<List<ReadMark>>

    @Query("INSERT OR REPLACE INTO read_marks SELECT :chat, COALESCE(MAX(seq), 0) FROM messages WHERE chat = :chat")
    suspend fun markRead(chat: String)

    @Query(
        "SELECT m.chat AS chat, COUNT(*) AS count FROM messages m LEFT JOIN read_marks r ON r.chat = m.chat " +
            "WHERE m.seq > COALESCE(r.seq, 0) AND m.sender != :me GROUP BY m.chat",
    )
    fun unread(me: String): Flow<List<Unread>>
}

@Database(entities = [Message::class, ReadMark::class], version = 1, exportSchema = false)
abstract class AppDatabase : RoomDatabase() {
    abstract fun messages(): MessageDao

    companion object {
        @Volatile private var instance: AppDatabase? = null

        fun get(context: Context): AppDatabase = instance ?: synchronized(this) {
            instance ?: Room.databaseBuilder(context.applicationContext, AppDatabase::class.java, "intercomm.db")
                .build().also { instance = it }
        }
    }
}
