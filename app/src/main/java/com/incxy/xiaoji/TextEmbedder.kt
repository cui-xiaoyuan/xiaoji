package com.incxy.xiaoji

import android.content.Context
import android.util.Log
import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import java.io.File
import kotlin.math.sqrt

/**
 * 中文文本向量：bge-small-zh-v1.5（int8 量化，512 维）。
 * 自己做 BERT WordPiece 分词，不依赖第三方分词库。
 */
class TextEmbedder(private val context: Context) {

    companion object {
        private const val TAG = "TextEmbedder"
        private const val MAX_TOKENS = 512
        private const val QUERY_PREFIX = "为这个句子生成表示以用于检索相关文章："
    }

    private var env: OrtEnvironment? = null
    private var session: OrtSession? = null
    private val vocab = HashMap<String, Int>(32768)

    @Volatile
    var ready = false
        private set

    @Synchronized
    fun load(): Boolean {
        if (ready) return true
        val dir = AppPaths.embeddingDir(context)
        val modelFile = File(dir, "model_quantized.onnx")
        val vocabFile = File(dir, "vocab.txt")
        if (!modelFile.isFile || !vocabFile.isFile) {
            Log.w(TAG, "向量模型缺失：$dir")
            return false
        }
        return runCatching {
            vocab.clear()
            vocabFile.useLines(Charsets.UTF_8) { lines ->
                lines.forEachIndexed { index, line ->
                    vocab[line.trimEnd('\r')] = index
                }
            }
            val environment = OrtEnvironment.getEnvironment()
            val options = OrtSession.SessionOptions().apply {
                setIntraOpNumThreads(2)
                setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
            }
            env = environment
            session = environment.createSession(modelFile.absolutePath, options)
            ready = true
            Log.i(TAG, "向量模型加载完成，词表 ${vocab.size}")
            true
        }.getOrElse {
            Log.e(TAG, "向量模型加载失败", it)
            false
        }
    }

    @Synchronized
    fun embed(text: String, isQuery: Boolean): FloatArray? {
        val engine = session ?: return null
        val environment = env ?: return null
        val input = if (isQuery) QUERY_PREFIX + text else text
        val ids = tokenize(input)

        val idsTensor = OnnxTensor.createTensor(environment, arrayOf(ids))
        val maskTensor = OnnxTensor.createTensor(environment, arrayOf(LongArray(ids.size) { 1L }))
        val typeTensor = OnnxTensor.createTensor(environment, arrayOf(LongArray(ids.size) { 0L }))
        return try {
            val inputs = HashMap<String, OnnxTensor>()
            inputs["input_ids"] = idsTensor
            inputs["attention_mask"] = maskTensor
            inputs["token_type_ids"] = typeTensor
            engine.run(inputs).use { result ->
                @Suppress("UNCHECKED_CAST")
                val out = result[0].value as Array<Array<FloatArray>>
                val vec = out[0][0].copyOf()
                var sum = 0f
                for (v in vec) sum += v * v
                val norm = sqrt(sum)
                if (norm > 1e-6f) {
                    for (i in vec.indices) vec[i] /= norm
                }
                vec
            }
        } catch (t: Throwable) {
            Log.e(TAG, "向量计算出错", t)
            null
        } finally {
            idsTensor.close()
            maskTensor.close()
            typeTensor.close()
        }
    }

    private fun tokenize(text: String): LongArray {
        val ids = ArrayList<Int>(32)
        ids.add(vocab["[CLS]"] ?: 101)
        for (token in basicTokenize(text)) {
            for (piece in wordpiece(token)) {
                ids.add(vocab[piece] ?: (vocab["[UNK]"] ?: 100))
                if (ids.size >= MAX_TOKENS - 1) break
            }
            if (ids.size >= MAX_TOKENS - 1) break
        }
        ids.add(vocab["[SEP]"] ?: 102)
        return LongArray(ids.size) { ids[it].toLong() }
    }

    private fun basicTokenize(text: String): List<String> {
        val out = ArrayList<String>(text.length)
        val buf = StringBuilder()
        fun flush() {
            if (buf.isNotEmpty()) {
                out.add(buf.toString())
                buf.setLength(0)
            }
        }
        for (ch in text.trim()) {
            when {
                ch.isWhitespace() -> flush()
                isCjk(ch) -> {
                    flush()
                    out.add(ch.toString())
                }
                isPunct(ch) -> {
                    flush()
                    out.add(ch.toString())
                }
                else -> buf.append(ch)
            }
        }
        flush()
        return out
    }

    private fun isCjk(ch: Char): Boolean {
        val code = ch.code
        return code in 0x4E00..0x9FFF || code in 0x3400..0x4DBF
    }

    private fun isPunct(ch: Char): Boolean {
        val code = ch.code
        if (code in 33..47 || code in 58..64 || code in 91..96 || code in 123..126) return true
        return when (ch) {
            '，', '。', '！', '？', '；', '：', '、', '（', '）', '《', '》',
            '“', '”', '‘', '’', '—', '…', '·', '【', '】', '「', '」',
            '『', '』', '〈', '〉', '～', '￥' -> true
            else -> false
        }
    }

    private fun wordpiece(word: String): List<String> {
        if (word.length > 100) return listOf("[UNK]")
        val chars = word.toCharArray()
        val out = ArrayList<String>(8)
        var start = 0
        while (start < chars.size) {
            var end = chars.size
            var piece: String? = null
            while (start < end) {
                val sub = chars.concatToString(start, end)
                val candidate = if (start > 0) "##$sub" else sub
                if (vocab.containsKey(candidate)) {
                    piece = candidate
                    break
                }
                end--
            }
            if (piece == null) return listOf("[UNK]")
            out.add(piece)
            start = end
        }
        return out
    }

    @Synchronized
    fun release() {
        runCatching { session?.close() }
        session = null
        env = null
        ready = false
    }
}
