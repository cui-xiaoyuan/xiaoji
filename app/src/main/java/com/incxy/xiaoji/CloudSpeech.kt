package com.incxy.xiaoji

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** No recordings on disk. Only the selected command after wake detection is supplied. */
internal object CloudSpeech {
    fun wav(samples:FloatArray, start:Int):ByteArray {
        require(start in samples.indices)
        val length = (samples.size-start)*2
        val b = ByteBuffer.allocate(44+length).order(ByteOrder.LITTLE_ENDIAN)
        b.put("RIFF".toByteArray()).putInt(36+length).put("WAVEfmt ".toByteArray()).putInt(16)
        b.putShort(1).putShort(1).putInt(16000).putInt(32000).putShort(2).putShort(16)
        b.put("data".toByteArray()).putInt(length)
        for (i in start until samples.size) b.putShort((samples[i].coerceIn(-1f,1f)*32767).toInt().toShort())
        return b.array()
    }

    fun recognize(key:String, samples:FloatArray, start:Int, requests:TurnRequests):String {
        require(key.isNotBlank())
        val boundary = "xiaoji-"+java.util.UUID.randomUUID()
        val header = ("--$boundary\r\nContent-Disposition: form-data; name=\"file\"; filename=\"speech.wav\"\r\n"+
            "Content-Type: audio/wav\r\n\r\n").toByteArray()
        val audio = wav(samples,start)
        val end = "\r\n--$boundary--\r\n".toByteArray()
        val conn = (URL("https://api.deepseek.com/v1/tools/asr").openConnection() as HttpURLConnection).apply {
            instanceFollowRedirects = false
            requestMethod = "POST"
            connectTimeout = 2000
            readTimeout = 3800
            doOutput = true
            setFixedLengthStreamingMode(header.size+audio.size+end.size)
            setRequestProperty("Authorization","Bearer $key")
            setRequestProperty("Content-Type","multipart/form-data; boundary=$boundary")
        }
        requests.attach(conn)
        try {
            conn.outputStream.use { it.write(header); it.write(audio); it.write(end) }
            if (conn.responseCode !in 200..299) throw AiClient.IOExceptionWithCode(conn.responseCode,"")
            return JSONObject(conn.inputStream.bufferedReader().use { it.readText() }).getString("text").trim()
        } finally {
            requests.detach(conn)
            conn.disconnect()
        }
    }
}
