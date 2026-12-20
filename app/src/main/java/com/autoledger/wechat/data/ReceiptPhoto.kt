package com.autoledger.wechat.data

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.autoledger.wechat.parser.WeChatReceipts
import com.autoledger.wechat.parser.WeChatSlip
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
import java.time.LocalDate
import java.time.ZoneId

/** Keep only parsed fields while the preview is open. The selected image never becomes an attachment. */
data class ReceiptPhoto(val slips: List<WeChatSlip>, val day: LocalDate,
    val fallbackTime: java.time.LocalTime = java.time.LocalTime.now().withNano(0).withSecond(0)) {
    val missingTime get() = slips.any { it.time == null }
    val missingDate get() = slips.any { it.date == null }
    fun statement(book: Long, zone: ZoneId = ZoneId.systemDefault()) = Statement(
        book, TransactionSource.WECHAT_FILE, slips.map { it.asRow(book, day, zone, fallbackTime) }, 0, photo = this
    )

    companion object {
        /** Called on the import I/O dispatcher, only after the user chooses a file. */
        fun read(bytes: ByteArray): ReceiptPhoto {
            val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
            if (options.outWidth !in 1..20000 || options.outHeight !in 1..20000)
                throw StatementFormatException("图片无法打开，请选择一张清晰的微信支付截图")
            options.inJustDecodeBounds = false
            while (options.outWidth.toLong() * options.outHeight / options.inSampleSize.coerceAtLeast(1) /
                options.inSampleSize.coerceAtLeast(1) > 5_000_000L) {
                options.inSampleSize = options.inSampleSize.coerceAtLeast(1) * 2
            }
            val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
                ?: throw StatementFormatException("图片读取失败，请选择 PNG 或 JPG 截图")
            return try { recognize(bitmap) } finally { bitmap.recycle() }
        }

        fun recognize(bitmap: Bitmap): ReceiptPhoto {
            val reader = TextRecognition.getClient(ChineseTextRecognizerOptions.Builder().build())
            val lines = try {
                val result = Tasks.await(reader.process(InputImage.fromBitmap(bitmap, 0)))
                result.textBlocks.flatMap { it.lines }.sortedWith(
                    compareBy({ it.boundingBox?.centerY() ?: 0 }, { it.boundingBox?.left ?: 0 })
                ).map { it.text.trim().replace(Regex("""(?<=[\u4e00-\u9fff])\s+(?=[\u4e00-\u9fff])"""), "") }
            } catch (_: java.util.concurrent.ExecutionException) {
                throw StatementFormatException("本机识别未完成，可以导入微信账单文件")
            } finally {
                reader.close()
            }
            val day = LocalDate.now()
            val slips = WeChatReceipts.parse(lines, day, screenshot = true).filter { it.time != null || it.incoming }
            if (slips.isEmpty()) throw StatementFormatException("请选带时间、商户、支付方式和金额的微信支付卡片，或显示本人领取金额的红包详情")
            return ReceiptPhoto(slips, day)
        }
    }
}
