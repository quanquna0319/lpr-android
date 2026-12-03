package com.lpr.fieldconfig.data.net

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.format.DateTimeParseException

class CameraWhitelistRecordTest {
    private val validJson = Json.parseToJsonElement(
        """{"enable_time":"2026-01-02 03:04:05","overdue_time":"2026-12-31 23:59:59","enable":1,"seg_time_start":"00:00:00","seg_time_end":"23:59:59","context":"车位, \"A\"\n第二行","plate":"示A12345","need_alarm":0}""",
    ).jsonObject

    private val stringFields = listOf(
        "enable_time",
        "overdue_time",
        "seg_time_start",
        "seg_time_end",
        "context",
        "plate",
    )

    @Test
    fun fromJsonObjectRequiresEveryStringFieldAndRejectsNonStrings() {
        val invalidValues = listOf(
            JsonNull,
            JsonPrimitive(1),
            JsonPrimitive(true),
            JsonObject(emptyMap()),
            JsonArray(emptyList()),
        )

        for (field in stringFields) {
            assertProtocolError(field, JsonObject(validJson.filterKeys { it != field }))
            for (invalid in invalidValues) {
                assertProtocolError(field, validJson.withField(field, invalid))
            }
        }
    }

    @Test
    fun fromJsonObjectRequiresIntegerFlagsAndRejectsCoercibleNonIntegers() {
        for (field in listOf("enable", "need_alarm")) {
            assertProtocolError(field, JsonObject(validJson.filterKeys { it != field }))
            for (invalid in listOf(
                JsonNull,
                JsonPrimitive("1"),
                JsonPrimitive(true),
                JsonPrimitive(1.5),
                JsonObject(emptyMap()),
                JsonArray(emptyList()),
            )) {
                val expectedDetail = if (invalid is JsonPrimitive && !invalid.isString) {
                    "不是整数"
                } else {
                    "类型错误"
                }
                assertRecordError(field, expectedDetail, validJson.withField(field, invalid))
            }
        }
    }

    @Test
    fun fromJsonObjectEnforcesFlagValuesAndNonBlankPlate() {
        assertEquals("enable must be 0 or 1", assertThrows(IllegalArgumentException::class.java) {
            CameraWhitelistRecord.fromJsonObject(validJson.withField("enable", JsonPrimitive(2)))
        }.message)

        assertEquals("need_alarm must be 0 or 1", assertThrows(IllegalArgumentException::class.java) {
            CameraWhitelistRecord.fromJsonObject(validJson.withField("need_alarm", JsonPrimitive(-1)))
        }.message)

        assertEquals("plate must not be blank", assertThrows(IllegalArgumentException::class.java) {
            CameraWhitelistRecord.fromJsonObject(validJson.withField("plate", JsonPrimitive("  ")))
        }.message)
    }

    @Test
    fun constructorUsesStrictDateTimeAndTimeFormats() {
        val record = CameraWhitelistRecord.fromJsonObject(validJson)
        val invalidRecords = listOf<() -> CameraWhitelistRecord>(
            { record.copy(enableTime = "2026-2-02 03:04:05") },
            { record.copy(enableTime = "2026-02-30 03:04:05") },
            { record.copy(overdueTime = "2026-12-31 24:00:00") },
            { record.copy(segTimeStart = "24:00:00") },
            { record.copy(segTimeEnd = "23:60:00") },
            { record.copy(segTimeEnd = "23:59:60") },
        )

        for (invalid in invalidRecords) {
            assertThrows(DateTimeParseException::class.java) { invalid() }
        }
    }

    @Test
    fun validRecordRoundTripsThroughExactProtocolObject() {
        val parsed = CameraWhitelistRecord.fromJsonObject(validJson)
        val reparsed = CameraWhitelistRecord.fromJsonObject(parsed.toJsonObject())

        assertEquals(validJson, parsed.toJsonObject())
        assertEquals(validJson.toString(), parsed.rawJson)
        assertTrue(parsed.sameContent(reparsed))
        assertFalse(parsed.toJsonObject().containsKey("rawJson"))
        assertFalse(parsed.toJsonObject().containsKey("raw_json"))
    }

    @Test
    fun unknownFieldsRemainInRawJsonButAreNotWrittenBack() {
        val extended = JsonObject(
            validJson + mapOf(
                "future_field" to JsonObject(mapOf("nested" to JsonPrimitive(42))),
            ),
        )

        val parsed = CameraWhitelistRecord.fromJsonObject(extended)

        assertEquals(extended.toString(), parsed.rawJson)
        assertEquals(validJson, parsed.toJsonObject())
        assertTrue(parsed.sameContent(parsed.copy(rawJson = "ignored")))
    }

    private fun JsonObject.withField(key: String, value: JsonElement): JsonObject =
        JsonObject(this + (key to value))

    private fun assertProtocolError(field: String, value: JsonObject) {
        assertRecordError(field, "类型错误", value)
    }

    private fun assertRecordError(field: String, detail: String, value: JsonObject) {
        val error = assertThrows(ProtocolException::class.java) {
            CameraWhitelistRecord.fromJsonObject(value)
        }
        assertEquals("白名单字段$detail：$field", error.message)
    }
}
