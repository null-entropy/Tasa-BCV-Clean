package com.tasabcv.app

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast

fun copyToClipboard(context: Context, text: String, label: String) {
    if (text.isBlank()) return
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    clipboard.setPrimaryClip(ClipData.newPlainText(label, text))
    Toast.makeText(
        context,
        context.getString(R.string.clipboard_copied, text, label),
        Toast.LENGTH_SHORT
    ).show()
}

fun copyRate(context: Context, rate: DolarRate, currency: String) {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    clipboard.setPrimaryClip(
        ClipData.newPlainText(
            context.getString(R.string.clipboard_clip_label_rate, currency),
            Format.number(rate.promedio)
        )
    )
    // Sin Toast: la píldora «Tasa copiada» de la tarjeta es el único aviso.
}
