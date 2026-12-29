package app.pixie.data

import android.content.Context
import androidx.room.AutoMigration
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Transaction
import androidx.room.Upsert
import androidx.room.withTransaction
import kotlinx.coroutines.flow.Flow

@Dao
interface PersonaDao {
    @Query("SELECT * FROM personas ORDER BY sortOrder ASC, name ASC")
    fun observeAll(): Flow<List<PersonaEntity>>

    @Query("SELECT * FROM personas ORDER BY sortOrder ASC, name ASC")
    suspend fun getAll(): List<PersonaEntity>

    @Query("SELECT * FROM personas WHERE id = :id")
    suspend fun get(id: String): PersonaEntity?

    @Query("SELECT * FROM personas WHERE id = :id")
    fun observe(id: String): Flow<PersonaEntity?>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(persona: PersonaEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(personas: List<PersonaEntity>)

    @Query("DELETE FROM personas WHERE id = :id AND builtIn = 0")
    suspend fun deleteCustom(id: String)

    @Query("DELETE FROM personas")
    suspend fun deleteAll()

    @Query("SELECT COUNT(*) FROM personas")
    suspend fun count(): Int
}

@Dao
interface ConversationDao {
    @Query("SELECT * FROM conversations WHERE isMain = 0 ORDER BY updatedAt DESC")
    fun observeSide(): Flow<List<ConversationEntity>>

    @Query("SELECT * FROM conversations WHERE id = :id")
    fun observe(id: String): Flow<ConversationEntity?>

    @Query("SELECT * FROM conversations WHERE id = :id")
    suspend fun get(id: String): ConversationEntity?

    @Query("SELECT * FROM conversations WHERE isMain = 1 LIMIT 1")
    suspend fun getMain(): ConversationEntity?

    @Query("SELECT * FROM conversations WHERE isMain = 1 LIMIT 1")
    fun observeMain(): Flow<ConversationEntity?>

    @Query("SELECT * FROM conversations")
    suspend fun getAll(): List<ConversationEntity>

    // Wichtig: @Upsert statt REPLACE. REPLACE löscht die Zeile zuerst und würde dabei per Fremdschlüssel alle Nachrichten mitlöschen.
    @Upsert
    suspend fun upsert(c: ConversationEntity)

    @Upsert
    suspend fun upsertAll(c: List<ConversationEntity>)

    @Query("DELETE FROM conversations WHERE id = :id AND isMain = 0")
    suspend fun deleteSide(id: String)

    @Query("DELETE FROM conversations")
    suspend fun deleteAll()

    @Query("SELECT COUNT(*) FROM conversations")
    fun observeCount(): Flow<Int>
}

@Dao
interface MessageDao {
    @Query("SELECT * FROM messages WHERE conversationId = :conversationId ORDER BY createdAt ASC, rowid ASC")
    fun observe(conversationId: String): Flow<List<MessageEntity>>

    @Query("SELECT * FROM messages WHERE conversationId = :conversationId ORDER BY createdAt ASC, rowid ASC")
    suspend fun getForConversation(conversationId: String): List<MessageEntity>

    @Query("SELECT * FROM messages ORDER BY createdAt ASC")
    suspend fun getAll(): List<MessageEntity>

    @Query("SELECT text FROM messages WHERE conversationId = :conversationId AND role = 'user' ORDER BY createdAt ASC LIMIT 1")
    suspend fun firstUserText(conversationId: String): String?

    @Query("SELECT COUNT(*) FROM messages WHERE conversationId = :conversationId")
    suspend fun countFor(conversationId: String): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(m: MessageEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(m: List<MessageEntity>)

    @Query("DELETE FROM messages WHERE id = :id")
    suspend fun delete(id: String)

    @Query("DELETE FROM messages WHERE conversationId = :conversationId")
    suspend fun deleteForConversation(conversationId: String)

    @Query("DELETE FROM messages")
    suspend fun deleteAll()

    @Query("SELECT COUNT(*) FROM messages")
    fun observeCount(): Flow<Int>

    /** Zuletzt gesendete Nachricht je Gespräch, für die Vorschau in der Liste. */
    @Query(
        "SELECT * FROM messages WHERE id IN (SELECT id FROM messages m2 WHERE m2.conversationId = messages.conversationId ORDER BY createdAt DESC, rowid DESC LIMIT 1)",
    )
    fun observeLast(): Flow<List<MessageEntity>>
}

@Dao
interface ProjectDao {
    @Query("SELECT * FROM projects ORDER BY createdAt ASC")
    fun observeAll(): Flow<List<ProjectEntity>>

    @Query("SELECT * FROM projects ORDER BY createdAt ASC")
    suspend fun getAll(): List<ProjectEntity>

    @Query("SELECT * FROM projects WHERE id = :id")
    suspend fun get(id: String): ProjectEntity?

    @Query("SELECT * FROM projects WHERE id = :id")
    fun observe(id: String): Flow<ProjectEntity?>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(p: ProjectEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(p: List<ProjectEntity>)

    @Query("DELETE FROM projects WHERE id = :id")
    suspend fun delete(id: String)

    @Query("DELETE FROM projects")
    suspend fun deleteAll()

    @Query("UPDATE conversations SET projectId = NULL WHERE projectId = :id")
    suspend fun detachConversations(id: String)

    @Query("UPDATE memories SET projectId = NULL WHERE projectId = :id")
    suspend fun detachMemories(id: String)

    @Query("UPDATE notes SET projectId = NULL WHERE projectId = :id")
    suspend fun detachNotes(id: String)

    @Query("UPDATE tasks SET projectId = NULL WHERE projectId = :id")
    suspend fun detachTasks(id: String)
}

@Dao
interface MemoryDao {
    @Query("SELECT * FROM memories ORDER BY updatedAt DESC")
    fun observeAll(): Flow<List<MemoryEntity>>

    @Query("SELECT * FROM memories ORDER BY updatedAt DESC")
    suspend fun getAll(): List<MemoryEntity>

    @Query("SELECT * FROM memories WHERE id = :id")
    suspend fun get(id: String): MemoryEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(m: MemoryEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(m: List<MemoryEntity>)

    @Query("DELETE FROM memories WHERE id = :id")
    suspend fun delete(id: String)

    @Query("DELETE FROM memories")
    suspend fun deleteAll()
}

@Dao
interface NoteDao {
    @Query("SELECT * FROM notes ORDER BY updatedAt DESC")
    fun observeAll(): Flow<List<NoteEntity>>

    @Query("SELECT * FROM notes ORDER BY updatedAt DESC")
    suspend fun getAll(): List<NoteEntity>

    @Query("SELECT * FROM notes WHERE id = :id")
    suspend fun get(id: String): NoteEntity?

    @Query("SELECT * FROM notes WHERE title LIKE '%' || :q || '%' OR body LIKE '%' || :q || '%' ORDER BY updatedAt DESC LIMIT 20")
    suspend fun search(q: String): List<NoteEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(n: NoteEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(n: List<NoteEntity>)

    @Query("DELETE FROM notes WHERE id = :id")
    suspend fun delete(id: String)

    @Query("DELETE FROM notes")
    suspend fun deleteAll()
}

@Dao
interface TaskDao {
    @Query("SELECT * FROM tasks ORDER BY done ASC, CASE WHEN dueAt IS NULL THEN 1 ELSE 0 END, dueAt ASC, createdAt DESC")
    fun observeAll(): Flow<List<TaskEntity>>

    @Query("SELECT * FROM tasks")
    suspend fun getAll(): List<TaskEntity>

    @Query("SELECT * FROM tasks WHERE id = :id")
    suspend fun get(id: String): TaskEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(t: TaskEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(t: List<TaskEntity>)

    @Query("DELETE FROM tasks WHERE id = :id")
    suspend fun delete(id: String)

    @Query("DELETE FROM tasks")
    suspend fun deleteAll()
}

@Dao
interface ActionDao {
    @Query("SELECT * FROM actions ORDER BY createdAt DESC")
    fun observeAll(): Flow<List<ActionEntity>>

    @Query("SELECT * FROM actions ORDER BY createdAt DESC")
    suspend fun getAll(): List<ActionEntity>

    @Query("SELECT COUNT(*) FROM actions WHERE status = 'pending'")
    fun observePendingCount(): Flow<Int>

    @Query("SELECT * FROM actions WHERE id = :id")
    suspend fun get(id: String): ActionEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(a: ActionEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(a: List<ActionEntity>)

    @Query("DELETE FROM actions WHERE status != 'pending'")
    suspend fun deleteDecided()

    @Query("DELETE FROM actions")
    suspend fun deleteAll()
}

@Dao
interface LogDao {
    @Query("SELECT * FROM activity_log ORDER BY ts DESC LIMIT 400")
    fun observe(): Flow<List<LogEntity>>

    @Query("SELECT * FROM activity_log ORDER BY ts DESC LIMIT 2000")
    suspend fun getAll(): List<LogEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(l: LogEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(l: List<LogEntity>)

    @Query("DELETE FROM activity_log WHERE ts < :before")
    suspend fun deleteOlder(before: Long)

    @Query("DELETE FROM activity_log")
    suspend fun deleteAll()
}

@Dao
interface WatchDao {
    @Query("SELECT * FROM watches ORDER BY createdAt DESC")
    fun observeAll(): Flow<List<WatchEntity>>

    @Query("SELECT * FROM watches ORDER BY createdAt DESC")
    suspend fun getAll(): List<WatchEntity>

    @Query("SELECT * FROM watches WHERE id = :id")
    suspend fun get(id: String): WatchEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(w: WatchEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(w: List<WatchEntity>)

    @Query("DELETE FROM watches WHERE id = :id")
    suspend fun delete(id: String)

    @Query("DELETE FROM watches")
    suspend fun deleteAll()
}

@Dao
interface GoalDao {
    @Query("SELECT * FROM goals ORDER BY done ASC, createdAt DESC")
    fun observeAll(): Flow<List<GoalEntity>>

    @Query("SELECT * FROM goals ORDER BY done ASC, createdAt DESC")
    suspend fun getAll(): List<GoalEntity>

    @Query("SELECT * FROM goals WHERE id = :id")
    suspend fun get(id: String): GoalEntity?

    @Query("SELECT * FROM goals WHERE id = :id")
    fun observe(id: String): Flow<GoalEntity?>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(g: GoalEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(g: List<GoalEntity>)

    @Query("DELETE FROM goals WHERE id = :id")
    suspend fun delete(id: String)

    @Query("DELETE FROM goals")
    suspend fun deleteAll()

    @Query("UPDATE tasks SET goalId = NULL WHERE goalId = :id")
    suspend fun detachTasks(id: String)
}

@Dao
interface TsDao {
    @Query("SELECT * FROM ts_overrides")
    fun observeAll(): Flow<List<TsOverrideEntity>>

    @Query("SELECT * FROM ts_overrides")
    suspend fun getAll(): List<TsOverrideEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(o: TsOverrideEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(o: List<TsOverrideEntity>)

    @Query("DELETE FROM ts_overrides WHERE date = :date")
    suspend fun delete(date: String)

    @Query("DELETE FROM ts_overrides")
    suspend fun deleteAll()
}

@Dao
interface GoalEventDao {
    @Query("SELECT * FROM goal_events WHERE goalId = :goalId ORDER BY at DESC")
    fun observe(goalId: String): Flow<List<GoalEventEntity>>

    @Query("SELECT * FROM goal_events WHERE goalId = :goalId ORDER BY at DESC LIMIT :n")
    suspend fun latest(goalId: String, n: Int): List<GoalEventEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(e: GoalEventEntity)

    @Query("DELETE FROM goal_events WHERE goalId = :goalId")
    suspend fun deleteFor(goalId: String)

    @Query("SELECT * FROM goal_events")
    suspend fun getAll(): List<GoalEventEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(e: List<GoalEventEntity>)

    @Query("DELETE FROM goal_events")
    suspend fun deleteAll()

    /** Die Dateien aller Einträge, für die Anzeige "Artefakte". */
    @Query("SELECT filesJson FROM goal_events WHERE goalId = :goalId AND filesJson IS NOT NULL ORDER BY at DESC")
    fun observeFiles(goalId: String): Flow<List<String>>
}

@Dao
interface AgentRunDao {
    @Query("SELECT * FROM agent_runs WHERE id = :id")
    suspend fun get(id: String): AgentRunEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(r: AgentRunEntity)

    @Query("SELECT * FROM agent_runs WHERE status IN ('running','paused') ORDER BY startedAt DESC")
    fun observeActive(): Flow<List<AgentRunEntity>>

    @Query("SELECT * FROM agent_runs ORDER BY startedAt DESC LIMIT :n")
    suspend fun recent(n: Int): List<AgentRunEntity>

    @Query("SELECT * FROM agent_runs WHERE status = 'interrupted' ORDER BY startedAt DESC LIMIT 1")
    suspend fun lastInterrupted(): AgentRunEntity?

    @Query("UPDATE agent_runs SET status = 'interrupted', endedAt = :now WHERE status IN ('running','paused')")
    suspend fun markInterrupted(now: Long)

    @Query("DELETE FROM agent_runs WHERE startedAt < :before")
    suspend fun deleteOlderThan(before: Long)
}

@Database(
    entities = [
        PersonaEntity::class, ConversationEntity::class, MessageEntity::class,
        ProjectEntity::class, MemoryEntity::class, NoteEntity::class, TaskEntity::class,
        ActionEntity::class, LogEntity::class, WatchEntity::class, GoalEntity::class, TsOverrideEntity::class, GoalEventEntity::class, AgentRunEntity::class,
    ],
    version = 9,
    exportSchema = true,
    autoMigrations = [AutoMigration(from = 1, to = 2), AutoMigration(from = 2, to = 3), AutoMigration(from = 3, to = 4), AutoMigration(from = 4, to = 5), AutoMigration(from = 5, to = 6), AutoMigration(from = 6, to = 7), AutoMigration(from = 7, to = 8), AutoMigration(from = 8, to = 9)],
)
abstract class PixieDb : RoomDatabase() {
    abstract fun personas(): PersonaDao
    abstract fun conversations(): ConversationDao
    abstract fun messages(): MessageDao
    abstract fun projects(): ProjectDao
    abstract fun memories(): MemoryDao
    abstract fun notes(): NoteDao
    abstract fun tasks(): TaskDao
    abstract fun actions(): ActionDao
    abstract fun log(): LogDao
    abstract fun watches(): WatchDao
    abstract fun goals(): GoalDao
    abstract fun timesheet(): TsDao
    abstract fun goalEvents(): GoalEventDao
    abstract fun runs(): AgentRunDao

    suspend fun replaceAll(
        personas: List<PersonaEntity>,
        conversations: List<ConversationEntity>,
        messages: List<MessageEntity>,
        projects: List<ProjectEntity> = emptyList(),
        memories: List<MemoryEntity> = emptyList(),
        notes: List<NoteEntity> = emptyList(),
        tasks: List<TaskEntity> = emptyList(),
        actions: List<ActionEntity> = emptyList(),
        log: List<LogEntity> = emptyList(),
        watches: List<WatchEntity> = emptyList(),
        goals: List<GoalEntity> = emptyList(),
        timesheet: List<TsOverrideEntity> = emptyList(),
        goalEvents: List<GoalEventEntity> = emptyList(),
    ) = withTransaction {
        messages().deleteAll()
        conversations().deleteAll()
        personas().deleteAll()
        projects().deleteAll()
        memories().deleteAll()
        notes().deleteAll()
        tasks().deleteAll()
        actions().deleteAll()
        log().deleteAll()
        watches().deleteAll()
        goals().deleteAll()
        timesheet().deleteAll()
        goalEvents().deleteAll()
        personas().upsertAll(personas)
        projects().upsertAll(projects)
        conversations().upsertAll(conversations)
        messages().upsertAll(messages)
        memories().upsertAll(memories)
        notes().upsertAll(notes)
        tasks().upsertAll(tasks)
        actions().upsertAll(actions)
        log().upsertAll(log)
        watches().upsertAll(watches)
        goals().upsertAll(goals)
        timesheet().upsertAll(timesheet)
        // Verläufe erst nach den Zielen, damit nichts ins Leere zeigt.
        goalEvents().upsertAll(goalEvents.filter { e -> goals.any { it.id == e.goalId } })
    }

    companion object {
        fun create(context: Context): PixieDb =
            Room.databaseBuilder<PixieDb>(java.io.File(context.filesDir, "pixie.db").absolutePath)
                .setDriver(androidx.sqlite.driver.bundled.BundledSQLiteDriver())
                .setQueryCoroutineContext(kotlinx.coroutines.Dispatchers.IO)
                .build()
    }
}
