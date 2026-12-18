package de.taschengeld.app

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.IsoFields
import java.util.concurrent.TimeUnit

/** A folder backups go to (the real one is a folder you picked; tests use a fake). */
interface BackupFolder {
    fun list(): List<String>
    fun write(name: String, text: String)
    fun delete(name: String)
}

/**
 * Automatic backup: once a day the whole app data goes into a JSON file in your folder.
 * One file per week (overwritten during the week), the last [KEEP] weeks are kept.
 * Restore: Hero → Import → Import file → pick the newest file.
 */
object AutoBackup {
    const val KEEP = 8
    const val PREFIX = "PocketQuest-backup-"
    private const val WORK = "auto-backup"
    private const val PREFS = "backup"

    data class Info(val folder: String?, val lastTs: Long, val lastFile: String, val error: String)

    fun fileName(d: LocalDate) =
        PREFIX + "%d-W%02d".format(d.get(IsoFields.WEEK_BASED_YEAR), d.get(IsoFields.WEEK_OF_WEEK_BASED_YEAR)) + ".json"

    /** Writes this week's file and removes the oldest beyond [KEEP]. Returns the file name. */
    fun run(folder: BackupFolder, json: String, today: LocalDate): String {
        val name = fileName(today)
        folder.write(name, json)
        folder.list().filter { it.startsWith(PREFIX) && it.endsWith(".json") }.sorted().dropLast(KEEP).forEach(folder::delete)
        return name
    }

    private fun prefs(c: Context) = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun info(c: Context): Info {
        val p = prefs(c)
        val uri = p.getString("uri", null)
        return Info(uri?.let { folderLabel(Uri.parse(it)) }, p.getLong("lastTs", 0), p.getString("lastFile", "") ?: "", p.getString("error", "") ?: "")
    }

    /** "primary:Documents/Backups" → "Documents/Backups" */
    fun folderLabel(tree: Uri): String =
        runCatching { DocumentsContract.getTreeDocumentId(tree).substringAfter(':').ifEmpty { "Internal storage" } }.getOrDefault(tree.toString())

    fun enable(c: Context, tree: Uri) {
        runCatching {
            c.contentResolver.takePersistableUriPermission(tree, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        }
        prefs(c).edit().putString("uri", tree.toString()).putString("error", "").commit()
        schedule(c)
        backupNow(c)
    }

    fun disable(c: Context) {
        prefs(c).getString("uri", null)?.let { u ->
            runCatching { c.contentResolver.releasePersistableUriPermission(Uri.parse(u), Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION) }
        }
        prefs(c).edit().clear().commit()
        WorkManager.getInstance(c).cancelUniqueWork(WORK)
    }

    fun schedule(c: Context) {
        if (prefs(c).getString("uri", null) == null) return
        WorkManager.getInstance(c).enqueueUniquePeriodicWork(WORK, ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequestBuilder<BackupWorker>(1, TimeUnit.DAYS).build())
    }

    /** Returns true when the file was written. */
    fun backupNow(c: Context): Boolean {
        val uri = prefs(c).getString("uri", null) ?: return false
        val today = LocalDate.now()
        val store = Store(c)
        val (s, e) = store.load(today)
        // nothing set up (fresh install or unreadable data): don't overwrite this week's backup with an empty one
        if (!store.hasData()) return false
        return runCatching { run(SafFolder(c, Uri.parse(uri)), Codec.encode(s, e), today) }.fold(
            { name -> prefs(c).edit().putLong("lastTs", System.currentTimeMillis()).putString("lastFile", name).putString("error", "").commit(); true },
            { err -> prefs(c).edit().putString("error", "Backup failed: ${err.message ?: err.javaClass.simpleName}. Choose the folder again.").commit(); false },
        )
    }

    fun lastText(i: Info): String = if (i.lastTs == 0L) "no backup yet" else {
        val t = Instant.ofEpochMilli(i.lastTs).atZone(ZoneId.systemDefault())
        "last ${shortDate(t.toLocalDate())}, %02d:%02d · ${i.lastFile}".format(t.hour, t.minute)
    }
}

class BackupWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result { AutoBackup.backupNow(applicationContext); return Result.success() }
}

/** A folder picked with the system picker (Storage Access Framework). */
class SafFolder(private val c: Context, private val tree: Uri) : BackupFolder {
    private val parent = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))

    private fun children(): Map<String, Uri> {
        val q = DocumentsContract.buildChildDocumentsUriUsingTree(tree, DocumentsContract.getDocumentId(parent))
        val out = HashMap<String, Uri>()
        c.contentResolver.query(q, arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null)?.use { cur ->
            while (cur.moveToNext()) out[cur.getString(1)] = DocumentsContract.buildDocumentUriUsingTree(tree, cur.getString(0))
        }
        return out
    }

    override fun list() = children().keys.toList()

    override fun write(name: String, text: String) {
        val doc = children()[name]
            ?: DocumentsContract.createDocument(c.contentResolver, parent, "application/json", name)
            ?: error("can't create $name")
        c.contentResolver.openOutputStream(doc, "wt")?.use { it.write(text.toByteArray()) } ?: error("can't write $name")
    }

    override fun delete(name: String) { children()[name]?.let { DocumentsContract.deleteDocument(c.contentResolver, it) } }
}
