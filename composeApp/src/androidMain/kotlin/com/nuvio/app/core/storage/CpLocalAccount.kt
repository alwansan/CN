package com.nuvio.app.core.storage

import android.graphics.BitmapFactory
import java.io.DataInputStream
import java.io.InputStream

/** Read only the profile and its embedded image from CP's LocalAccountStore (CNML v1–v3). */
internal data class CpLocalAccount(val name: String, val avatar: ByteArray) {
    companion object {
        const val MAX_AVATAR_BYTES = 2 * 1024 * 1024
        private const val MAX_ARCHIVE_BYTES = 24 * 1024 * 1024

        fun read(source: InputStream): CpLocalAccount {
            val archive = source.readNBytesCompat(MAX_ARCHIVE_BYTES + 1)
            require(archive.size <= MAX_ARCHIVE_BYTES)
            val input = DataInputStream(archive.inputStream())
            require(input.readInt() == 0x434e4d4c)
            val version = input.readInt()
            require(version in 1..3)
            val name = input.readUTF().trim()
            require(name.length in 1..80 && name.none(Char::isISOControl))
            val size = input.readInt()
            require(size in 0..MAX_AVATAR_BYTES && size <= input.available())
            val avatar = ByteArray(size).also(input::readFully)

            // Consume bounded list sections to reject truncated files before staging anything.
            fun count() = input.readInt().also { require(it in 0..100_000) }
            fun item() {
                input.readUTF()
                input.readUTF()
                input.readLong()
                if (version >= 2) input.readUTF()
            }
            repeat(version + 3) { repeat(count()) { item() } }
            repeat(count()) {
                input.readUTF()
                repeat(count()) { input.readUTF() }
            }
            repeat(count()) {
                input.readUTF()
                item()
            }
            if (version >= 2) repeat(count()) {
                input.readUTF()
                input.readUTF()
            }
            require(input.read() == -1)
            require(avatar.isEmpty() || isJpeg(avatar)) { "Invalid CP avatar" }
            return CpLocalAccount(name, avatar)
        }

        fun isJpeg(bytes: ByteArray): Boolean {
            if (bytes.size !in 4..MAX_AVATAR_BYTES) return false
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            return bounds.outMimeType == "image/jpeg" && bounds.outWidth in 1..2048 && bounds.outHeight in 1..2048
        }

        private fun InputStream.readNBytesCompat(limit: Int): ByteArray {
            val result = java.io.ByteArrayOutputStream()
            val buffer = ByteArray(8192)
            while (result.size() < limit) {
                val count = read(buffer, 0, minOf(buffer.size, limit - result.size()))
                if (count <= 0) break
                result.write(buffer, 0, count)
            }
            return result.toByteArray()
        }
    }
}
