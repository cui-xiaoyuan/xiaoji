package com.incxy.xiaoji

import android.content.Context
import java.io.File

/**
 * 模型和数据的存放位置。
 * 模型优先放在外部私有目录（/sdcard/Android/data/包名/files/models），方便用 adb push。
 */
object AppPaths {
    private fun externalRoot(context: Context): File =
        context.getExternalFilesDir(null) ?: context.filesDir

    fun modelsDir(context: Context): File {
        val ext = File(externalRoot(context), "models")
        val inner = File(context.filesDir, "models")
        return when {
            ext.isDirectory -> ext
            inner.isDirectory -> inner
            else -> ext
        }
    }

    fun kwsDir(context: Context): File = File(modelsDir(context), "kws")

    fun asrDir(context: Context): File = File(modelsDir(context), "asr")

    fun vadFile(context: Context): File = File(modelsDir(context), "vad/silero_vad.onnx")

    fun embeddingDir(context: Context): File = File(modelsDir(context), "embedding")

    fun recordsDir(context: Context): File {
        val ext = File(externalRoot(context), "records")
        val inner = File(context.filesDir, "records")
        return when {
            ext.isDirectory -> ext
            inner.isDirectory -> inner
            else -> ext.apply { mkdirs() }
        }
    }

    fun knowledgeDir(context: Context): File = File(context.filesDir, "knowledge")

    /** 检查唤醒模型是否齐全 */
    fun missingKwsFiles(context: Context): List<String> {
        val dir = kwsDir(context)
        return listOf(
            "encoder-epoch-12-avg-2-chunk-16-left-64.int8.onnx",
            "decoder-epoch-12-avg-2-chunk-16-left-64.onnx",
            "joiner-epoch-12-avg-2-chunk-16-left-64.int8.onnx",
            "tokens.txt",
            "keywords.txt"
        ).filter { !File(dir, it).isFile }
    }

    /** 检查识别模型是否齐全 */
    fun missingAsrFiles(context: Context): List<String> {
        val dir = asrDir(context)
        return listOf("model.int8.onnx", "tokens.txt").filter { !File(dir, it).isFile }
    }

    fun missingVadFiles(context: Context): List<String> {
        return if (vadFile(context).isFile) emptyList() else listOf("vad/silero_vad.onnx")
    }

    fun missingEmbeddingFiles(context: Context): List<String> {
        val dir = embeddingDir(context)
        return listOf("model_quantized.onnx", "vocab.txt").filter { !File(dir, it).isFile }
    }

    fun modelsReady(context: Context): Boolean =
        missingKwsFiles(context).isEmpty() &&
            missingAsrFiles(context).isEmpty() &&
            missingVadFiles(context).isEmpty()
}
