package dev.blitz.openhandsmobile

import android.database.Cursor
import android.database.MatrixCursor
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract.Document
import android.provider.DocumentsContract.Root
import android.provider.DocumentsProvider
import android.webkit.MimeTypeMap
import java.io.File
import java.io.FileNotFoundException

/**
 * Shows OpenCode's workspace (/root/workspace in the app's Linux environment) as a
 * "Pocket Coder" location in Android's Files app, so generated files can be opened,
 * shared, or copied to Downloads. Only the system file picker can use it
 * (MANAGE_DOCUMENTS), and only files inside the workspace are reachable.
 */
class WorkspaceDocumentsProvider : DocumentsProvider() {

    private val baseDir: File
        get() = File(context!!.filesDir, "ubuntu/root/workspace").apply { mkdirs() }

    override fun onCreate(): Boolean = true

    override fun queryRoots(projection: Array<out String>?): Cursor {
        val result = MatrixCursor(projection ?: ROOT_PROJECTION)
        result.newRow().apply {
            add(Root.COLUMN_ROOT_ID, ROOT_ID)
            add(Root.COLUMN_DOCUMENT_ID, docIdFor(baseDir))
            add(Root.COLUMN_TITLE, "Pocket Coder")
            add(Root.COLUMN_SUMMARY, "Files OpenCode creates")
            add(
                Root.COLUMN_FLAGS,
                Root.FLAG_SUPPORTS_CREATE or Root.FLAG_SUPPORTS_IS_CHILD or Root.FLAG_LOCAL_ONLY
            )
            add(Root.COLUMN_ICON, R.mipmap.ic_launcher)
            add(Root.COLUMN_MIME_TYPES, "*/*")
            add(Root.COLUMN_AVAILABLE_BYTES, baseDir.freeSpace)
        }
        return result
    }

    override fun queryDocument(documentId: String, projection: Array<out String>?): Cursor {
        val result = MatrixCursor(projection ?: DOCUMENT_PROJECTION)
        addRow(result, fileFor(documentId))
        return result
    }

    override fun queryChildDocuments(
        parentDocumentId: String,
        projection: Array<out String>?,
        sortOrder: String?
    ): Cursor {
        val result = MatrixCursor(projection ?: DOCUMENT_PROJECTION)
        val parent = fileFor(parentDocumentId)
        parent.listFiles()
            ?.filter { !it.name.startsWith(".") && isInside(it) }
            ?.sortedWith(compareBy({ !it.isDirectory }, { it.name.lowercase() }))
            ?.forEach { addRow(result, it) }
        return result
    }

    override fun openDocument(documentId: String, mode: String, signal: CancellationSignal?): ParcelFileDescriptor {
        val file = fileFor(documentId)
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.parseMode(mode))
    }

    override fun createDocument(parentDocumentId: String, mimeType: String, displayName: String): String {
        val parent = fileFor(parentDocumentId)
        val safeName = displayName.replace('/', '_')
        val stem = safeName.substringBeforeLast('.', safeName)
        val ext = if (safeName.contains('.')) "." + safeName.substringAfterLast('.') else ""
        var file = File(parent, safeName)
        var n = 1
        while (file.exists()) {
            file = File(parent, "$stem ($n)$ext")
            n++
        }
        val ok = if (mimeType == Document.MIME_TYPE_DIR) file.mkdir() else file.createNewFile()
        if (!ok) throw FileNotFoundException("Couldn't create $displayName")
        return docIdFor(file)
    }

    override fun deleteDocument(documentId: String) {
        val file = fileFor(documentId)
        if (file == baseDir.canonicalFile || !file.deleteRecursively()) {
            throw FileNotFoundException("Couldn't delete $documentId")
        }
    }

    override fun renameDocument(documentId: String, displayName: String): String {
        val file = fileFor(documentId)
        val target = File(file.parentFile, displayName.replace('/', '_'))
        if (!file.renameTo(target)) throw FileNotFoundException("Couldn't rename $documentId")
        return docIdFor(target)
    }

    override fun isChildDocument(parentDocumentId: String, documentId: String): Boolean = try {
        fileFor(documentId).path.startsWith(fileFor(parentDocumentId).path + File.separator)
    } catch (e: FileNotFoundException) {
        false
    }

    override fun getDocumentType(documentId: String): String = mimeTypeOf(fileFor(documentId))

    // ------------------------------------------------------------------

    private fun docIdFor(file: File): String = file.canonicalPath

    /** Resolves a document id, refusing anything outside the workspace (e.g. via symlinks). */
    private fun fileFor(documentId: String): File {
        val file = File(documentId).canonicalFile
        if (!isInside(file)) throw FileNotFoundException("Not in the workspace: $documentId")
        if (!file.exists()) throw FileNotFoundException("Missing: $documentId")
        return file
    }

    private fun isInside(file: File): Boolean {
        val base = baseDir.canonicalPath
        val path = file.canonicalPath
        return path == base || path.startsWith(base + File.separator)
    }

    private fun addRow(result: MatrixCursor, file: File) {
        var flags = 0
        if (file.isDirectory) {
            flags = flags or Document.FLAG_DIR_SUPPORTS_CREATE
        } else if (file.canWrite()) {
            flags = flags or Document.FLAG_SUPPORTS_WRITE
        }
        if (file.canonicalPath != baseDir.canonicalPath) {
            flags = flags or Document.FLAG_SUPPORTS_DELETE or Document.FLAG_SUPPORTS_RENAME
        }
        result.newRow().apply {
            add(Document.COLUMN_DOCUMENT_ID, docIdFor(file))
            add(Document.COLUMN_DISPLAY_NAME, if (file.canonicalPath == baseDir.canonicalPath) "workspace" else file.name)
            add(Document.COLUMN_SIZE, if (file.isFile) file.length() else null)
            add(Document.COLUMN_MIME_TYPE, mimeTypeOf(file))
            add(Document.COLUMN_LAST_MODIFIED, file.lastModified())
            add(Document.COLUMN_FLAGS, flags)
        }
    }

    companion object {
        const val AUTHORITY = "dev.blitz.openhandsmobile.documents"
        const val ROOT_ID = "workspace"

        private val ROOT_PROJECTION = arrayOf(
            Root.COLUMN_ROOT_ID, Root.COLUMN_DOCUMENT_ID, Root.COLUMN_TITLE, Root.COLUMN_SUMMARY,
            Root.COLUMN_FLAGS, Root.COLUMN_ICON, Root.COLUMN_MIME_TYPES, Root.COLUMN_AVAILABLE_BYTES,
        )
        private val DOCUMENT_PROJECTION = arrayOf(
            Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_SIZE,
            Document.COLUMN_MIME_TYPE, Document.COLUMN_LAST_MODIFIED, Document.COLUMN_FLAGS,
        )

        // Code and text files Android has no MIME type for still open in text viewers.
        private val TEXT_EXTENSIONS = setOf(
            "py", "js", "mjs", "cjs", "ts", "tsx", "jsx", "json", "jsonc", "md", "txt", "sh", "bash",
            "toml", "yaml", "yml", "ini", "cfg", "conf", "env", "log", "csv", "tsv", "c", "h", "cpp",
            "hpp", "cc", "java", "kt", "kts", "go", "rs", "rb", "php", "lua", "sql", "swift", "dart",
            "gradle", "properties", "xml", "css", "scss", "vue", "svelte", "gitignore", "dockerfile",
        )

        fun mimeTypeOf(file: File): String {
            if (file.isDirectory) return Document.MIME_TYPE_DIR
            val ext = file.extension.lowercase()
            if (ext == "html" || ext == "htm") return "text/html"
            MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext)?.let { return it }
            return if (ext in TEXT_EXTENSIONS || file.name.lowercase() in TEXT_EXTENSIONS) "text/plain"
            else "application/octet-stream"
        }
    }
}
