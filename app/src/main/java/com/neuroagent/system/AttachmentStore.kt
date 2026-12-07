/*
 * NeuroAgent - Autonomous AI Agent for Android
 * Copyright (C) 2026 NeuroAgent contributors
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */
package com.neuroagent.system

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import android.util.Log
import java.io.File
import java.util.UUID

/**
 * Inlines image attachments: scales the picked image down to a long edge of 1024 px and
 * re-encodes it as JPEG into app-private storage. The original content:// URI is volatile
 * (the picker grants access only for this session), so the agent cannot reference it later.
 *
 * ImageDecoder (API 28+) also applies EXIF orientation; the API 26-27 fallback does not,
 * which is why minSdk is documented as a minor limitation on older devices.
 */
object AttachmentStore {
    private const val TAG = "AttachmentStore"
    const val MAX_EDGE = 1024
    const val JPEG_QUALITY = 85

    fun dir(context: Context): File = File(context.filesDir, "attachments").apply { mkdirs() }

    /** Returns the stored JPEG path, or null if the URI did not decode to a bitmap. */
    fun import(context: Context, uri: Uri): String? {
        val bmp = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            decodeApi28(context, uri)
        } else {
            decodeLegacy(context, uri)
        } ?: return null
        val scaled = scaleDown(bmp)
        val target = File(dir(context), UUID.randomUUID().toString() + ".jpg")
        return try {
            target.outputStream().use { scaled.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, it) }
            target.absolutePath
        } catch (e: Exception) {
            Log.w(TAG, "Failed to store attachment", e)
            null
        } finally {
            scaled.recycle()
        }
    }

    fun import(context: Context, path: String): String? {
        val file = File(path)
        if (!file.isFile) return null
        return import(context, Uri.fromFile(file))
    }

    private fun decodeApi28(context: Context, uri: Uri): Bitmap? = runCatching {
        val source = ImageDecoder.createSource(context.contentResolver, uri)
        ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
            val maxEdge = maxOf(info.size.width, info.size.height).coerceAtLeast(1)
            val sample = sampleSize(maxEdge)
            if (sample > 1) decoder.setTargetSampleSize(sample)
            decoder.setMutableRequired(false)
        }.let { bmp ->
            // ImageDecoder may return a hardware bitmap; copy to ARGB_8888 so JPEG encode works.
            if (bmp.config == Bitmap.Config.HARDWARE) {
                val copy = bmp.copy(Bitmap.Config.ARGB_8888, false)
                bmp.recycle()
                copy ?: bmp
            } else bmp
        }
    }.getOrNull()

    private fun decodeLegacy(context: Context, uri: Uri): Bitmap? = runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, bounds)
        }
        val maxEdge = maxOf(bounds.outWidth, bounds.outHeight).coerceAtLeast(1)
        val opts = BitmapFactory.Options().apply { inSampleSize = sampleSize(maxEdge) }
        context.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, opts)
        }
    }.getOrNull()

    private fun sampleSize(maxEdge: Int): Int {
        var sample = 1
        while (maxEdge / sample > MAX_EDGE * 2) sample *= 2
        return sample
    }

    private fun scaleDown(src: Bitmap): Bitmap {
        val maxEdge = maxOf(src.width, src.height)
        if (maxEdge <= MAX_EDGE) return src
        val ratio = MAX_EDGE.toFloat() / maxEdge
        val w = (src.width * ratio).toInt().coerceAtLeast(1)
        val h = (src.height * ratio).toInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(src, w, h, true)
    }
}
