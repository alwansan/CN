package com.nuvio.app.core.storage

import android.graphics.BitmapFactory
import android.util.Base64
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.InputStream
import java.io.OutputStream

/** The CNML layout from CP LocalAccountStore: versions 1–3 for reads, v3 for writes. */
internal data class CpLocalAccount(
    val name: String,
    val avatar: ByteArray = byteArrayOf(),
    val lists: Map<Section, List<Row>> = emptyMap(),
    val known: Map<String, List<String>> = emptyMap(),
    val inbox: Map<String, Row> = emptyMap(),
    val configuration: Map<String, String> = emptyMap(),
) {
    enum class Section { FAVORITE, WATCH_LATER, WATCHED, SUBSCRIPTION, PROGRESS, STATE }
    data class Row(val id: String, val title: String, val positionMs: Long, val payload: String)

    fun withPreferences(entries: Map<String, ByteArray>): CpLocalAccount {
        val rows = lists[Section.STATE].orEmpty().filterNot { it.id.startsWith(preferencePrefix) }.toMutableList()
        for ((key, bytes) in entries.toSortedMap()) {
            val encoded = Base64.encodeToString(bytes, Base64.NO_WRAP)
            encoded.chunked(16_000).forEachIndexed { index, chunk ->
                rows.add(Row("$preferencePrefix${key}_$index", key, index.toLong(), chunk))
            }
        }
        return copy(lists = lists + (Section.STATE to rows))
    }

    fun preferences(): Map<String, ByteArray> = lists[Section.STATE].orEmpty()
        .filter { it.id.startsWith(preferencePrefix) }
        .groupBy(Row::title)
        .mapValues { (key, rows) ->
            require(key.matches(identifier))
            val encoded = buildString {
                rows.sortedBy(Row::positionMs).forEachIndexed { index, row ->
                    require(row.positionMs == index.toLong() && row.id == "$preferencePrefix${key}_$index")
                    append(row.payload)
                }
            }
            Base64.decode(encoded, Base64.DEFAULT)
        }

    fun encode(): ByteArray {
        val bytes = ByteArrayOutputStream()
        val bounded = object : OutputStream() {
            override fun write(value: Int) {
                require(bytes.size() < MAX_ARCHIVE_BYTES)
                bytes.write(value)
            }
            override fun write(data: ByteArray, offset: Int, length: Int) {
                require(length <= MAX_ARCHIVE_BYTES - bytes.size())
                bytes.write(data, offset, length)
            }
        }
        DataOutputStream(bounded).use { out ->
            out.writeInt(magic)
            out.writeInt(3)
            out.writeUTF(name)
            require(avatar.size <= MAX_AVATAR_BYTES)
            out.writeInt(avatar.size)
            out.write(avatar)
            for (section in Section.entries) {
                val rows = lists[section].orEmpty()
                out.writeCount(rows.size)
                rows.forEach { out.writeRow(it) }
            }
            out.writeCount(known.size)
            known.forEach { (id, episodes) ->
                out.writeUTF(id)
                out.writeCount(episodes.size)
                episodes.forEach(out::writeUTF)
            }
            out.writeCount(inbox.size)
            inbox.forEach { (id, row) ->
                out.writeUTF(id)
                out.writeRow(row)
            }
            out.writeCount(configuration.size)
            configuration.forEach { (key, value) ->
                out.writeUTF(key)
                out.writeUTF(value)
            }
        }
        return bytes.toByteArray()
    }

    companion object {
        const val MAX_AVATAR_BYTES = 2 * 1024 * 1024
        internal const val MAX_ARCHIVE_BYTES = 24 * 1024 * 1024
        private const val MAX_ROWS = 100_000
        private const val magic = 0x434e4d4c
        private const val preferencePrefix = "cn_pref_"
        private val identifier = Regex("[A-Za-z0-9_-]{1,100}")

        fun read(source: InputStream): CpLocalAccount = read(source.readBounded(MAX_ARCHIVE_BYTES))

        fun read(bytes: ByteArray): CpLocalAccount {
            require(bytes.size <= MAX_ARCHIVE_BYTES)
            val input = DataInputStream(bytes.inputStream())
            require(input.readInt() == magic)
            val version = input.readInt()
            require(version in 1..3)
            val name = input.readUTF().trim()
            require(name.length in 1..80 && name.none(Char::isISOControl))
            val size = input.readInt()
            require(size in 0..MAX_AVATAR_BYTES && size <= input.available())
            val avatar = ByteArray(size).also(input::readFully)
            fun row(): Row {
                val id = input.readUTF().also { require(it.matches(identifier)) }
                val title = input.readUTF().also { require(it.length <= 1024) }
                val position = input.readLong().coerceAtLeast(0)
                val payload = if (version >= 2) input.readUTF().also { require(it.length <= 20_000) } else ""
                return Row(id, title, position, payload)
            }
            val lists = buildMap {
                for (section in Section.entries) {
                    if (version == 1 && section == Section.PROGRESS || version < 3 && section == Section.STATE) continue
                    val rows = List(input.readCount()) { row() }
                    require(rows.map(Row::id).toSet().size == rows.size)
                    put(section, rows)
                }
            }
            val known = buildMap {
                repeat(input.readCount()) {
                    val id = input.readUTF().also { require(it.matches(identifier)) }
                    require(put(id, List(input.readCount()) { input.readUTF().also { require(it.matches(identifier)) } }) == null)
                }
            }
            val inbox = buildMap {
                repeat(input.readCount()) {
                    val key = input.readUTF()
                    require(key.split(':').let { it.size == 2 && it.all(identifier::matches) })
                    require(put(key, row()) == null)
                }
            }
            val config = buildMap {
                if (version >= 2) repeat(input.readCount()) {
                    val key = input.readUTF().also { require(it.matches(identifier)) }
                    require(put(key, input.readUTF().also { require(it.length <= 4096) }) == null)
                }
            }
            require(input.read() == -1)
            require(avatar.isEmpty() || isJpeg(avatar)) { "Invalid CP avatar" }
            return CpLocalAccount(name, avatar, lists, known, inbox, config)
        }

        fun isJpeg(bytes: ByteArray): Boolean {
            if (bytes.size !in 4..MAX_AVATAR_BYTES) return false
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            return bounds.outMimeType == "image/jpeg" && bounds.outWidth in 1..2048 && bounds.outHeight in 1..2048
        }

        private fun DataInputStream.readCount(): Int = readInt().also { require(it in 0..MAX_ROWS) }

        private fun DataOutputStream.writeCount(count: Int) {
            require(count in 0..MAX_ROWS)
            writeInt(count)
        }

        private fun DataOutputStream.writeRow(row: Row) {
            writeUTF(row.id)
            writeUTF(row.title)
            writeLong(row.positionMs)
            writeUTF(row.payload)
        }
    }
}

internal fun InputStream.readBounded(limit: Int): ByteArray {
    val result = ByteArrayOutputStream()
    val buffer = ByteArray(8192)
    while (true) {
        val size = read(buffer)
        if (size < 0) return result.toByteArray()
        require(size <= limit - result.size()) { "Account file exceeds its size limit" }
        result.write(buffer, 0, size)
    }
}
