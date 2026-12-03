package com.lpr.fieldconfig.data

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class CsvCodecTest {
    private val createdAt = 1_700_000_000_000L

    @Test
    fun whitelistExportHasExactSourceHeaderBomAndRoundTripsQuotedFields() {
        val entry = WhitelistEntry(
            id = 9,
            deviceId = 2,
            sourceId = "DEMO-1",
            plate = "示A12345",
            enabled = true,
            createdAt = createdAt,
            expiresAt = createdAt + 86_400_000L,
            useTimeRange = true,
            timeStart = "08:00:00",
            timeEnd = "20:00:00",
            alarm = true,
            vehicleCode = "DEMO",
            remark = "车位, \"A\"\n第二行",
        )

        val bytes = WhitelistCsv.export(listOf(entry))
        assertArrayEquals(byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()), bytes.copyOfRange(0, 3))
        val text = bytes.toString(Charsets.UTF_8)
        assertTrue(text.startsWith("\uFEFFID,车牌号码,是否启用,建档时间,过期时间,启用时间段,时间段,报警,车辆代码,车牌备注\r\n"))
        assertTrue(text.contains("\"车位, \"\"A\"\"\n第二行\""))

        val imported = WhitelistCsv.import(text)
        assertTrue(imported.errors.toString(), imported.isSuccessful)
        val actual = imported.rows.single()
        assertEquals(entry.sourceId, actual.sourceId)
        assertEquals(entry.plate, actual.plate)
        assertEquals(entry.enabled, actual.enabled)
        assertEquals(entry.createdAt, actual.createdAt)
        assertEquals(entry.expiresAt, actual.expiresAt)
        assertEquals(entry.useTimeRange, actual.useTimeRange)
        assertEquals(entry.timeStart, actual.timeStart)
        assertEquals(entry.timeEnd, actual.timeEnd)
        assertEquals(entry.alarm, actual.alarm)
        assertEquals(entry.vehicleCode, actual.vehicleCode)
        assertEquals(entry.remark, actual.remark)
    }

    @Test
    fun whitelistImportNormalizesPlateCaseAndWhitespace() {
        val rows = listOf(
            WhitelistCsv.HEADER,
            listOf("row-1", "  示a12345  ", "是", CsvCodec.formatTimestamp(createdAt), "", "否", "00:00:00-23:59:59", "否", "", ""),
        )
        val imported = WhitelistCsv.import(CsvCodec.export(rows).toString(Charsets.UTF_8))
        assertTrue(imported.errors.toString(), imported.isSuccessful)
        assertEquals("示A12345", imported.rows.single().plate)
    }

    @Test
    fun plateCsvRoundTripsSourceFieldsAndQuotes() {
        val record = PlateRecord(
            id = 5,
            sourceId = "P-5",
            plate = "示B54321",
            capturedAt = createdAt,
            plateColor = "蓝色",
            triggerType = "地感, 视频",
            plateType = "蓝牌",
        )
        val imported = PlateCsv.import(PlateCsv.export(listOf(record)).toString(Charsets.UTF_8))
        assertTrue(imported.errors.toString(), imported.isSuccessful)
        val actual = imported.rows.single()
        assertEquals(record.sourceId, actual.sourceId)
        assertEquals(record.plate, actual.plate)
        assertEquals(record.capturedAt, actual.capturedAt)
        assertEquals(record.plateColor, actual.plateColor)
        assertEquals(record.triggerType, actual.triggerType)
        assertEquals(record.plateType, actual.plateType)
    }

    @Test
    fun exportBlocksFormulaPrefixesInEveryWhitelistField() {
        val safe = WhitelistEntry(plate = "示A12345", createdAt = createdAt)
        assertThrows(CsvExportException::class.java) {
            WhitelistCsv.export(listOf(safe.copy(remark = "=SUM(A1)")))
        }
        assertThrows(CsvExportException::class.java) {
            WhitelistCsv.export(listOf(safe.copy(vehicleCode = "+DEMO")))
        }
        assertThrows(CsvExportException::class.java) {
            WhitelistCsv.export(listOf(safe.copy(plate = "=A12345")))
        }
    }

    @Test
    fun importReportsFormulaRowAndKeepsValidRows() {
        val rows = mutableListOf(WhitelistCsv.HEADER)
        rows.add(
            listOf(
                "bad", "示A12345", "是", CsvCodec.formatTimestamp(createdAt), "", "否",
                "00:00:00-23:59:59", "否", "DEMO", "=1+1",
            ),
        )
        rows.add(
            listOf(
                "good", "示B54321", "是", CsvCodec.formatTimestamp(createdAt), "", "否",
                "00:00:00-23:59:59", "否", "DEMO", "普通备注",
            ),
        )
        val imported = WhitelistCsv.import(CsvCodec.export(rows).toString(Charsets.UTF_8))
        assertFalse(imported.isSuccessful)
        assertEquals(1, imported.rows.size)
        assertEquals("示B54321", imported.rows.single().plate)
        assertEquals(2, imported.errors.single().rowNumber)
        assertTrue(imported.errors.single().issues.any { it.code.name == "FORMULA_INJECTION" })
    }

    @Test
    fun malformedRowsDoNotDiscardLaterValidPlateRows() {
        val rows = mutableListOf(PlateCsv.HEADER)
        rows.add(listOf("bad", CsvCodec.formatTimestamp(createdAt), "=A12345", "蓝色", "视频", "蓝牌"))
        rows.add(listOf("wrong", "column-count"))
        rows.add(listOf("good", CsvCodec.formatTimestamp(createdAt), "示C67890", "蓝色", "视频", "蓝牌"))
        val imported = PlateCsv.import(CsvCodec.export(rows).toString(Charsets.UTF_8))
        assertFalse(imported.isSuccessful)
        assertEquals(1, imported.rows.size)
        assertEquals("示C67890", imported.rows.single().plate)
        assertEquals(listOf(2, 3), imported.errors.map { it.rowNumber })
    }

    @Test
    fun parserRejectsUnclosedQuotesAndQuoteMisuse() {
        assertTrue(CsvCodec.parse("a,b\n1,\"open").errors.isNotEmpty())
        assertTrue(CsvCodec.parse("a,b\n1,bad\"quote").errors.isNotEmpty())
    }
}
