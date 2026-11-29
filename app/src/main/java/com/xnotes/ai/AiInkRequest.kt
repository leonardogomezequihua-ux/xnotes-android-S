package com.xnotes.ai

import android.graphics.Bitmap

/**
 * A selection the user asked the tutor to read. [bitmap] is the cleaned dark-on-white crop;
 * [solve] asks for the working to be solved rather than only transcribed. [id] tells two requests
 * for the same kind of crop apart, so the panel converts each one once.
 */
class AiInkRequest(val bitmap: Bitmap, val solve: Boolean) {
    val id: Long = System.nanoTime()
}
