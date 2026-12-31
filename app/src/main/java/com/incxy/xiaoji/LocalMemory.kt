package com.incxy.xiaoji

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.KeyStore
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

internal data class SyncStatus(val count: Int = 0, val checked: Long = 0, val busy: Boolean = false,
                               val message: String = "")
internal data class Entry(val id: String, val kind: String, val day: String, val title: String,
                          val section: String, val body: String, val fields: Map<String,String>,
                          val version: Int, val reference: Boolean, val seq: Long, val clientId: String = "",
                          val timestamp:Long=0, val raw:String="", val pending:Boolean=false) {
    companion object {
        fun parse(r: JSONObject): Entry {
            val extra = r.getJSONObject("extra")
            val f = extra.optJSONObject("fields") ?: JSONObject()
            val fields = f.keys().asSequence().associateWith { f.optString(it) }
            return Entry(r.getString("id"),r.getString("kind"),if (r.isNull("day")) "" else r.getString("day"),
                r.getString("title"),r.getString("section"),r.getString("body"),fields,r.getInt("version"),
                r.getString("state")=="reference",r.getLong("seq"),extra.optString("client_id",""),
                extra.optLong("timestamp",0L),extra.optString("raw",""))
        }
    }
}

internal data class Mirror(val after: Long = 0, val stamp: String = "", val rows: Map<String,JSONObject> = emptyMap()) {
    val entries = rows.values.map(Entry::parse)
    fun pull(fetch: (Long,String) -> JSONObject): Mirror {
        val copy = LinkedHashMap(rows)
        var seq = after
        var token = stamp
        var restarted = false
        while (true) {
            val page = fetch(seq,token)
            check(page.getBoolean("ok"))
            if (page.optBoolean("reset")) {
                check(!restarted && seq != 0L)
                copy.clear()
                restarted = true
                seq = 0L
                token = ""
                continue
            }
            val delta = page.getJSONArray("changes")
            check(delta.length() <= 100)
            for (i in 0 until delta.length()) {
                val row = delta.getJSONObject(i)
                val id = row.getString("id")
                val next = row.getLong("seq")
                check(next > seq)
                seq = next
                if (row.optBoolean("removed")) copy.remove(id) else {
                    check(row.getString("state") in setOf("current","reference"))
                    copy.remove(id)
                    copy[id] = row
                }
            }
            check(seq == page.getLong("after"))
            token = page.getString("stamp")
            if (!page.getBoolean("more")) {
                check(copy.size == page.getInt("count"))
                return if (!restarted && after == seq && stamp == token) this else Mirror(seq,token,copy)
            }
            check(delta.length() > 0)
        }
    }
    fun encode() = JSONObject().put("after",after).put("stamp",stamp)
        .put("rows",JSONArray(rows.values.toList())).toString().toByteArray()
    companion object {
        fun decode(bytes: ByteArray): Mirror {
            val json = JSONObject(String(bytes,Charsets.UTF_8))
            val rows = json.getJSONArray("rows")
            val map = (0 until rows.length()).map { rows.getJSONObject(it) }.associateBy { it.getString("id") }
            check(rows.length()==map.size)
            return Mirror(json.getLong("after"),json.getString("stamp"),map)
        }
    }
}

/** Encrypt the whole small projection before AtomicFile writes any bytes. */
internal class MemoryVault(context: Context) {
    private val file = AtomicFile(File(context.noBackupFilesDir,"memory-v1.gcm"))
    private val alias = "xiaoji.cache.v1"
    private val cipher = DeviceCipher(alias)
    fun read(): Mirror = Mirror.decode(cipher.open(file.readFully()))
    fun write(data: Mirror) {
        val sealed = cipher.seal(data.encode())
        val out = file.startWrite()
        try {
            out.write(sealed)
            file.finishWrite(out)
        } catch (e: Exception) {
            file.failWrite(out)
            throw e
        }
    }
    fun clear() {
        file.delete()
        KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.deleteEntry(alias)
    }
}

internal object LocalMemory {
    private val executor = Executors.newSingleThreadExecutor()
    private val pending = AtomicBoolean(false)
    private val state = MutableStateFlow(SyncStatus())
    val status = state.asStateFlow()
    @Volatile private var current: Mirror? = null
    val entries get() = current?.entries.orEmpty()
    val available get() = current != null
    fun owner() = entries.singleOrNull { it.kind=="profile" && !it.reference && it.section=="一、基本信息" &&
        it.title=="姓名" && it.fields["项目"]=="姓名" }?.fields?.get("内容")?.trim()
        ?.takeIf { Regex("[一-鿿]{2,5}").matches(it) }

    fun refresh(context: Context) {
        val app = context.applicationContext
        if (!pending.compareAndSet(false,true)) return
        executor.execute {
            pending.set(false)
            val settings = Settings(app)
            if (!settings.localMemory) return@execute
            val vault = MemoryVault(app)
            val prefs = app.getSharedPreferences("memory_sync",Context.MODE_PRIVATE)
            if (current==null) current = runCatching { vault.read() }.getOrNull()
            val client = MemoryClient(app)
            val old = current
            val before = SyncStatus(old?.rows?.size ?: 0,if (old!=null) prefs.getLong("checked",0) else 0)
            state.value = before.copy(busy=true)
            try {
                check(client.paired)
                val writes = RecordStore.unsyncedChanges()
                val fresh = (old ?: Mirror()).pull(client::syncPage)
                if (!settings.localMemory) return@execute
                if (fresh !== old) vault.write(fresh)
                current = fresh
                PortraitReview.refresh(app,fresh.entries,changed=fresh !== old)
                RecordStore.synced(writes)
                val now = System.currentTimeMillis()
                prefs.edit().putLong("checked",now).apply()
                state.value = SyncStatus(fresh.rows.size,now)
            } catch (_: Exception) {
                state.value = before.copy(message = when {
                    !client.paired -> "尚未绑定本地同步"
                    old==null -> "首次同步未完成，请检查网络"
                    else -> "同步失败，正在使用上次的副本"
                })
            }
        }
    }
    // Called on the dialogue worker. Wait behind the incremental pull on the serial executor.
    fun refreshForQuestion(context: Context): Boolean {
        refresh(context)
        return runCatching {
            executor.submit<Boolean> {
                val result = state.value
                available && result.checked > 0 && !result.busy && result.message.isBlank()
            }.get(6, java.util.concurrent.TimeUnit.SECONDS)
        }.getOrDefault(false)
    }
    fun disable(context: Context) {
        val app = context.applicationContext
        Settings(app).localMemory=false
        PortraitReview.reset(app)
        current = null
        state.value=SyncStatus(message="正在清除本地副本")
        executor.execute {
            current = null
            val cleared = runCatching { MemoryVault(app).clear() }.isSuccess
            state.value=SyncStatus(message=if (cleared) "已清除本地副本" else "清除失败，请重试")
        }
    }
}

internal class DeviceCipher(private val alias: String, private val keyProvider: (() -> SecretKey)? = null) {
    private fun key(): SecretKey {
        keyProvider?.let { return it() }
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(alias,null) as? SecretKey)?.let { return it }
        val spec = KeyGenParameterSpec.Builder(alias,KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256).build()
        return KeyGenerator.getInstance("AES","AndroidKeyStore").apply { init(spec) }.generateKey()
    }
    fun open(bytes: ByteArray): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE,key(),GCMParameterSpec(128,bytes,0,12))
        return cipher.doFinal(bytes,12,bytes.size-12)
    }
    fun seal(bytes: ByteArray): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE,key())
        check(cipher.iv.size==12)
        return cipher.iv + cipher.doFinal(bytes)
    }
}
