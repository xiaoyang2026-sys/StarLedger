package com.autoledger.wechat.data

import android.util.Xml
import org.xmlpull.v1.XmlPullParser
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.charset.Charset
import java.nio.charset.CharacterCodingException
import java.util.zip.ZipInputStream

private const val MAX_ROWS = 50000
private const val MAX_COLUMNS = 128
private const val MAX_BYTES = 24 * 1024 * 1024

fun InputStream.readLedgerFile(limit: Int = MAX_BYTES): ByteArray {
    val buffer = ByteArray(8192)
    val out = ByteArrayOutputStream()
    while (true) {
        val read = read(buffer)
        if (read < 0) break
        require(out.size() + read <= limit) { "文件过大，请按月份分批导入" }
        out.write(buffer, 0, read)
    }
    return out.toByteArray()
}

object StatementFile {
    fun read(bytes: ByteArray): List<List<String>> {
        if (bytes.size >= 4 && bytes[0] == 0x50.toByte() && bytes[1] == 0x4b.toByte()) {
            return xlsx(bytes)
        }
        val text = try {
            Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString()
        } catch (_: CharacterCodingException) {
            Charset.forName("GB18030").newDecoder().decode(ByteBuffer.wrap(bytes)).toString()
        }
        return csv(text.removePrefix("\uFEFF"))
    }

    /** Quoted fields may contain commas, doubled quotes and embedded line breaks. */
    fun csv(text: String): List<List<String>> {
        val rows = mutableListOf<List<String>>()
        var row = mutableListOf<String>()
        val field = StringBuilder()
        var quoted = false
        var pos = 0
        val delimiter = if (text.lineSequence().take(50).any { it.count { ch -> ch == ',' } >= 2 }) ',' else '\t'
        fun finishField() {
            require(row.size < MAX_COLUMNS)
            row.add(field.toString())
            field.clear()
        }
        fun finishRow() {
            finishField()
            require(rows.size < MAX_ROWS)
            if (row.any { it.isNotBlank() }) rows.add(row)
            row = mutableListOf()
        }
        while (pos < text.length) {
            val ch = text[pos++]
            when {
                ch == '"' && quoted && text.getOrNull(pos) == '"' -> {
                    field.append('"')
                    pos++
                }
                ch == '"' && (quoted || field.isEmpty()) -> quoted = !quoted
                !quoted && ch == delimiter -> finishField()
                !quoted && (ch == '\n' || ch == '\r') -> {
                    if (ch == '\r' && text.getOrNull(pos) == '\n') pos++
                    finishRow()
                }
                else -> field.append(ch)
            }
            require(field.length <= 65536)
        }
        require(!quoted) { "CSV 引号不完整，请使用原始账单文件" }
        if (row.isNotEmpty() || field.isNotEmpty()) finishRow()
        return rows
    }

    private fun xlsx(bytes: ByteArray): List<List<String>> {
        var strings = emptyList<String>()
        var sheet: ByteArray? = null
        ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
            var remaining = MAX_BYTES * 2
            var count = 0
            while (true) {
                val entry = zip.nextEntry ?: break
                require(++count <= 512)
                val data = zip.readLedgerFile(remaining)
                remaining -= data.size
                when (entry.name) {
                    "xl/sharedStrings.xml" -> strings = sharedStrings(data)
                    "xl/worksheets/sheet1.xml" -> sheet = data
                }
            }
        }
        return worksheet(requireNotNull(sheet) { "请选择解压后的 XLSX 文件" }, strings)
    }

    private fun parser(bytes: ByteArray): XmlPullParser = Xml.newPullParser().apply {
        setFeature(XmlPullParser.FEATURE_PROCESS_DOCDECL, false)
        setInput(ByteArrayInputStream(bytes), null)
    }

    private fun sharedStrings(bytes: ByteArray): List<String> {
        val xml = parser(bytes)
        val strings = mutableListOf<String>()
        val text = StringBuilder()
        while (xml.next() != XmlPullParser.END_DOCUMENT) {
            if (xml.eventType == XmlPullParser.START_TAG && xml.name == "t") {
                text.append(xml.nextText())
                require(text.length <= 65536)
            } else if (xml.eventType == XmlPullParser.END_TAG && xml.name == "si") {
                require(strings.size < MAX_ROWS * 8)
                strings.add(text.toString())
                text.clear()
            }
        }
        return strings
    }

    private fun worksheet(bytes: ByteArray, strings: List<String>): List<List<String>> {
        val xml = parser(bytes)
        val table = mutableListOf<List<String>>()
        var row = mutableListOf<String>()
        var column = 0
        var kind: String? = null
        val value = StringBuilder()
        while (xml.next() != XmlPullParser.END_DOCUMENT) {
            if (xml.eventType == XmlPullParser.START_TAG) {
                when (xml.name) {
                    "row" -> row = mutableListOf()
                    "c" -> {
                        val ref = xml.getAttributeValue(null, "r").orEmpty().takeWhile { it in 'A'..'Z' }
                        require(ref.length <= 3)
                        column = if (ref.isEmpty()) row.size else ref.fold(0) { n, c -> n * 26 + (c - 'A') + 1 } - 1
                        require(column in 0 until MAX_COLUMNS)
                        kind = xml.getAttributeValue(null, "t")
                        value.clear()
                    }
                    "t", "v" -> {
                        value.append(xml.nextText())
                        require(value.length <= 65536)
                    }
                }
            } else if (xml.eventType == XmlPullParser.END_TAG) {
                when (xml.name) {
                    "c" -> {
                        while (row.size <= column) row.add("")
                        row[column] = if (kind == "s") strings[value.toString().toInt()] else value.toString()
                    }
                    "row" -> {
                        require(table.size < MAX_ROWS)
                        table.add(row)
                    }
                }
            }
        }
        return table
    }
}
