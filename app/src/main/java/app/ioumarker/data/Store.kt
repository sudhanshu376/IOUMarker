package app.ioumarker.data

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import app.ioumarker.core.Entry
import app.ioumarker.core.Ledger
import app.ioumarker.core.Reader
import app.ioumarker.core.Snapshot
import app.ioumarker.core.Writer
import app.ioumarker.core.key
import app.ioumarker.core.put

/** Signed entries, exactly as signed. Rows are only ever added. */
@Entity(tableName = "entries")
class EntryRow(@PrimaryKey val id: String, val data: ByteArray)

@Entity(tableName = "people")
class PersonRow(@PrimaryKey val id: String, val position: Int, val data: ByteArray)

@Entity(tableName = "meta")
class MetaRow(@PrimaryKey val name: String, val data: ByteArray)

@Dao
interface LedgerDao {
    @Query("SELECT * FROM entries") fun entries(): List<EntryRow>
    @Query("SELECT * FROM people ORDER BY position") fun people(): List<PersonRow>
    @Query("SELECT data FROM meta WHERE name = :name") fun meta(name: String): ByteArray?
    @Insert(onConflict = OnConflictStrategy.IGNORE) fun addEntries(rows: List<EntryRow>)
    @Insert(onConflict = OnConflictStrategy.REPLACE) fun putPeople(rows: List<PersonRow>)
    @Insert(onConflict = OnConflictStrategy.REPLACE) fun putMeta(row: MetaRow)
    @Query("DELETE FROM meta WHERE name = :name") fun deleteMeta(name: String)
}

@Database(entities = [EntryRow::class, PersonRow::class, MetaRow::class], version = 1, exportSchema = false)
abstract class LedgerDb : RoomDatabase() {
    abstract fun dao(): LedgerDao
}

class Store(context: Context) {
    private val db = Room.databaseBuilder(context, LedgerDb::class.java, "ledger.db")
        // Every save must survive a sudden power cut: losing a signed entry would look like tampering.
        .setJournalMode(RoomDatabase.JournalMode.TRUNCATE)
        .build()
    private val dao = db.dao()

    fun load(): Ledger? {
        val me = Reader(dao.meta(ME) ?: return null)
        return Ledger(
            me.text(), me.list { key() },
            dao.people().map { with(Snapshot) { Reader(it.data).readPerson() } },
            dao.entries().map { Entry.fromBytes(it.data) }.associateBy { it.id },
        )
    }

    fun save(old: Ledger?, new: Ledger) = db.runInTransaction {
        dao.putMeta(MetaRow(ME, Writer().text(new.name).list(new.myKeys) { put(it) }.bytes()))
        dao.addEntries(new.entries.values.filter { old == null || it.id !in old.entries }.map { EntryRow(it.id.toString(), it.toBytes()) })
        dao.putPeople(new.people.withIndex().filter { (i, p) -> old?.people?.getOrNull(i) != p }.map { (i, p) ->
            PersonRow(p.id.toString(), i, with(Snapshot) { Writer().apply { writePerson(p) } }.bytes())
        })
        dao.deleteMeta(INCOMING)
    }

    /** A ledger received from an old phone, kept until that phone signs the handover. */
    var incoming: ByteArray?
        get() = dao.meta(INCOMING)
        set(value) = if (value == null) dao.deleteMeta(INCOMING) else dao.putMeta(MetaRow(INCOMING, value))

    private companion object {
        const val ME = "me"
        const val INCOMING = "incoming"
    }
}
