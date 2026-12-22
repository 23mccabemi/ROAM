package com.michael.roam.ui.parts

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter

/** Black on white in every theme, with the quiet border scanners need. */
@Composable
fun Qr(text: String, modifier: Modifier = Modifier) {
    val bits = remember(text) {
        runCatching { QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 0, 0, mapOf(EncodeHintType.MARGIN to 0)) }.getOrNull()
    }
    Canvas(modifier.aspectRatio(1f).clip(RoundedCornerShape(20.dp)).background(Color.White).padding(20.dp).semantics { contentDescription = "Invite code to scan" }) {
        if (bits == null) return@Canvas
        // Whole pixels per square, so no hairline gaps appear between them.
        val cell = (size.width / bits.width).toInt().coerceAtLeast(1).toFloat()
        val left = (size.width - cell * bits.width) / 2
        val top = (size.height - cell * bits.height) / 2
        for (y in 0 until bits.height) {
            var x = 0
            while (x < bits.width) {
                if (!bits.get(x, y)) { x++; continue }
                val from = x
                while (x < bits.width && bits.get(x, y)) x++
                drawRect(Color.Black, Offset(left + from * cell, top + y * cell), Size((x - from) * cell, cell))
            }
        }
    }
}
