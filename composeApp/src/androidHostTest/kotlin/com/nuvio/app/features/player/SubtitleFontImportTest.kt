package com.nuvio.app.features.player

import android.app.Application
import java.io.File
import java.nio.ByteBuffer
import kotlinx.coroutines.test.runTest
import nuvio.composeapp.generated.resources.Res
import org.jetbrains.compose.resources.ExperimentalResourceApi
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class SubtitleFontImportTest {
    @OptIn(ExperimentalResourceApi::class)
    @Test
    fun importedFontSurvivesReloadAndDuplicateImport() = runTest {
        PlayerSettingsStorage.initialize(RuntimeEnvironment.getApplication())
        val bytes = Res.readBytes("font/jetbrains_sans_regular.ttf")
        val font = SubtitleFonts.import("Custom.ttf", bytes)
        try {
            assertEquals(font, SubtitleFonts.installed().single { it.id == font.id })
            assertEquals(font, SubtitleFonts.import("Renamed.ttf", bytes))
            assertNotNull(SubtitleFontStorage.fontFamily(font.id))
            val native = loadMpvSubtitleFont(font.id)
            assertEquals("JetBrains Sans Regular", native.family)
            assertTrue(File(native.directory, "font.ttf").readBytes().contentEquals(bytes))
            assertFailsWith<IllegalArgumentException> { SubtitleFonts.import("Invalid.ttf", bytes.copyOf(30)) }
            assertEquals(listOf(font), SubtitleFonts.installed())
            SubtitleFonts.remove(font.id)
            assertNull(SubtitleFontStorage.read(font.id))
            assertTrue(!File(native.directory).exists())
        } finally {
            SubtitleFonts.remove(font.id)
        }
    }

    @Test
    fun assSelectsTheExactFaceInsteadOfTheTypographicFamily() {
        val values = listOf(16 to "STC", 1 to "STC Bold", 4 to "STC Bold", 6 to "STC-Bold")
        val strings = values.map { (_, name) -> name.toByteArray(Charsets.UTF_16BE) }
        val tableStart = 28
        val recordsSize = 6 + 12 * values.size
        val font = ByteBuffer.allocate(tableStart + recordsSize + strings.sumOf { it.size })
        font.putInt(0x00010000).putShort(1).position(12)
        font.putInt(0x6e616d65).putInt(0).putInt(tableStart).putInt(font.capacity() - tableStart)
        font.putShort(0).putShort(values.size.toShort()).putShort(recordsSize.toShort())
        var offset = 0
        values.zip(strings).forEach { (record, name) ->
            font.putShort(3).putShort(1).putShort(0x0409).putShort(record.first.toShort())
                .putShort(name.size.toShort()).putShort(offset.toShort())
            offset += name.size
        }
        strings.forEach { font.put(it) }
        assertEquals("STC Bold", openTypeSubtitleFaceName(font.array()))
        // The same metadata with CFF outlines is matched by name ID 6.
        font.putInt(0, 0x4f54544f)
        assertEquals("STC-Bold", openTypeSubtitleFaceName(font.array()))
        // Missing full name in a TrueType file falls back to its legacy family, not ID 16.
        font.putInt(0, 0x00010000)
        font.putShort(tableStart + 6 + 12 * 2 + 6, 0)
        assertEquals("STC Bold", openTypeSubtitleFaceName(font.array()))
    }

    @Test
    fun localAssDecodesUnicodeBeforeIdentifyingTheSubtitleFormat() {
        val ass = "[Script Info]\r\n[Events]\r\nDialogue: 0,0:00:01.00,0:00:02.00,Default,,0,0,0,,اختبار"
        for (charset in listOf(Charsets.UTF_8, Charsets.UTF_16LE, Charsets.UTF_16BE)) {
            val decoded = "\uFEFF$ass".toByteArray(charset).inputStream().readSubtitleText()
            assertEquals(ass, decoded)
            assertEquals(androidx.media3.common.MimeTypes.TEXT_SSA, PlayerSubtitleUtils.sniffSubtitleMimeType(decoded, "track"))
        }
    }
}
