package com.nuvio.app.core.storage

import android.content.ContentResolver
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import java.io.File
import java.io.IOException

/** Resolve Cinemana paths in the shared root or a previously granted document tree. */
internal class CinemanaDocuments(
    val resolver: ContentResolver,
    private val tree: Uri,
    private val readLegacy: Boolean = false,
) {
    data class Child(val uri: Uri, val name: String, val mime: String)

    private val directRoot = CinemanaStorage.directRoot(tree)
    private val direct = directRoot != null

    fun folder(parts: List<String>, create: Boolean): Uri =
        parts.fold(mediaRoot(create)) { parent, part -> directory(parent, part, create) }

    fun logFolder(): Uri = folder(listOf("work", "log"), create = true)

    private fun mediaRoot(create: Boolean): Uri {
        val rootFile = directRoot
        if (rootFile != null) {
            val root = rootFile
            if (root.absoluteFile != root.canonicalFile) throw IOException("Cinemana root is redirected")
            if (create && !root.isDirectory) root.mkdirs()
            if (!root.isDirectory) throw IOException("Cinemana folder does not exist")
            return tree
        }
        val root = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        val selectedName = name(root) ?: throw IOException("Cannot read the selected folder")
        if (selectedName.equals("AlwanCinema", ignoreCase = true)) {
            throw IOException("Select Cinemana or its parent instead")
        }
        if (selectedName == CinemanaStorage.ROOT_NAME) return root
        val legacy = CinemanaStorage.LEGACY_ROOT_NAME
        if (readLegacy && !create) {
            if (selectedName == legacy) return root
            if (find(root, CinemanaStorage.ROOT_NAME) == null) return directory(root, legacy, create = false)
        }
        if (selectedName == legacy) throw IOException("Select Download or Download/cn")
        return directory(root, CinemanaStorage.ROOT_NAME, create)
    }

    fun find(folder: Uri, name: String): Child? {
        require(validComponent(name))
        if (direct) return File(localFile(folder), name).takeIf(File::exists)?.let(::child)
        val matches = children(folder).filter { it.name == name }
        if (matches.size > 1) throw IOException("Ambiguous Cinemana document")
        return matches.firstOrNull()
    }

    fun createFile(folder: Uri, mime: String, name: String): Uri {
        require(validComponent(name))
        if (direct) {
            val file = localFile(Uri.fromFile(File(localFile(folder), name)))
            if (!file.createNewFile()) throw IOException("Cinemana file already exists")
            return Uri.fromFile(file)
        }
        val child = DocumentsContract.createDocument(resolver, folder, mime, name)
            ?: throw IOException("Could not create Cinemana document")
        try {
            if (name(child) != name) throw IOException("Document provider changed the requested name")
            return child
        } catch (error: Exception) {
            runCatching { DocumentsContract.deleteDocument(resolver, child) }
            throw error
        }
    }

    fun children(directory: Uri): List<Child> {
        if (direct) return localFile(directory).listFiles()?.mapNotNull(::child)
            ?: throw IOException("Unable to read Cinemana folder")
        val contents = DocumentsContract.buildChildDocumentsUriUsingTree(tree, DocumentsContract.getDocumentId(directory))
        val columns = arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE)
        return resolver.query(contents, columns, null, null, null)?.use { cursor ->
            buildList {
                while (cursor.moveToNext()) {
                    val uri = DocumentsContract.buildDocumentUriUsingTree(tree, cursor.getString(0))
                    add(Child(uri, cursor.getString(1).orEmpty(), cursor.getString(2).orEmpty()))
                }
            }
        } ?: throw IOException("Unable to read Cinemana folder")
    }

    fun delete(uri: Uri): Boolean = if (direct) localFile(uri).delete()
        else DocumentsContract.deleteDocument(resolver, uri)

    fun pruneEmptyMediaFolders(parts: List<String>) {
        require(parts.size in 1..2 && !parts.first().equals("work", ignoreCase = true))
        // File.delete removes a directory only if it is still empty. SAF providers may
        // recursively remove contents added between listing and deletion.
        if (!direct) return
        for (depth in parts.size downTo 1) {
            val directory = folder(parts.take(depth), create = false)
            if (children(directory).isNotEmpty() || !delete(directory)) return
        }
    }

    fun rename(uri: Uri, name: String): Uri? {
        require(validComponent(name))
        if (!direct) return DocumentsContract.renameDocument(resolver, uri, name)
        val from = localFile(uri)
        val to = localFile(Uri.fromFile(File(from.parentFile, name)))
        if (to.exists()) return null
        return Uri.fromFile(to).takeIf { from.renameTo(to) }
    }

    private fun child(file: File): Child? {
        if (file.canonicalFile != file.absoluteFile) return null
        return Child(Uri.fromFile(file), file.name, if (file.isDirectory) Document.MIME_TYPE_DIR else "")
    }

    private fun localFile(uri: Uri): File {
        val file = File(checkNotNull(uri.path)).absoluteFile
        val root = checkNotNull(directRoot).absoluteFile
        if (uri.scheme != "file" || (file != root && !file.path.startsWith(root.path + File.separator)) || file.canonicalFile != file) {
            throw IOException("Path is outside Cinemana")
        }
        return file
    }

    private fun name(uri: Uri): String? =
        resolver.query(uri, arrayOf(Document.COLUMN_DISPLAY_NAME), null, null, null)
            ?.use { if (it.moveToFirst()) it.getString(0) else null }

    private fun directory(parent: Uri, name: String, create: Boolean): Uri {
        val child = find(parent, name)
        if (child != null) {
            if (child.mime != Document.MIME_TYPE_DIR) throw IOException("Folder name already used by a file")
            return child.uri
        }
        if (!create) throw IOException("Cinemana folder does not exist")
        if (direct) {
            val result = localFile(Uri.fromFile(File(localFile(parent), name)))
            if (!result.mkdir() && !result.isDirectory) throw IOException("Could not create Cinemana folder")
            return Uri.fromFile(result)
        }
        val result = DocumentsContract.createDocument(resolver, parent, Document.MIME_TYPE_DIR, name)
            ?: throw IOException("Could not create Cinemana folder")
        if (name(result) != name) throw IOException("Document provider changed the folder name")
        return result
    }

    companion object {
        fun validComponent(value: String): Boolean = value.isNotBlank() && value != "." && value != ".." &&
            !value.any { it == '/' || it == '\\' || it.isISOControl() }
    }
}
