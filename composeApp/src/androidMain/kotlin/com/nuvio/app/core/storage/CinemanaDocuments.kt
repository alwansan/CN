package com.nuvio.app.core.storage

import android.content.ContentResolver
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import java.io.IOException

/** Resolve logical paths with the selected document tree, never through guessed Android paths. */
internal class CinemanaDocuments(val resolver: ContentResolver, private val tree: Uri) {
    data class Child(val uri: Uri, val name: String, val mime: String)

    fun folder(parts: List<String>, create: Boolean): Uri =
        parts.fold(mediaRoot(create)) { parent, part -> directory(parent, part, create) }

    fun logFolder(): Uri {
        val root = mediaRoot(create = true)
        val work = directory(root, "work", create = true)
        return directory(work, if (name(root) == "AlwanCinema") "logs" else "log", create = true)
    }

    private fun mediaRoot(create: Boolean): Uri {
        val root = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        if (name(root) in rootNames) return root
        // Keep an existing CN/CP root; recognize P11.1 without moving its files.
        val existing = rootNames.firstOrNull { find(root, it)?.mime == Document.MIME_TYPE_DIR }
        return directory(root, existing ?: rootNames.first(), create)
    }

    fun find(folder: Uri, name: String): Child? {
        require(validComponent(name))
        val matches = children(folder).filter { it.name == name }
        if (matches.size > 1) throw IOException("Ambiguous Cinemana document")
        return matches.firstOrNull()
    }

    fun createFile(folder: Uri, mime: String, name: String): Uri {
        require(validComponent(name))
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
        val result = DocumentsContract.createDocument(resolver, parent, Document.MIME_TYPE_DIR, name)
            ?: throw IOException("Could not create Cinemana folder")
        if (name(result) != name) throw IOException("Document provider changed the folder name")
        return result
    }

    companion object {
        private val rootNames = listOf("Cinemana", "AlwanCinema")

        fun validComponent(value: String): Boolean = value.isNotBlank() && value != "." && value != ".." &&
            !value.any { it == '/' || it == '\\' || it.isISOControl() }
    }
}
