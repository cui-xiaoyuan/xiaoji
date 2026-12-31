package com.incxy.xiaoji

import android.content.Context

class Settings(context: Context) {

    private val sp = context.getSharedPreferences("xiaoji_settings", Context.MODE_PRIVATE)

    var quietHours: QuietHours
        get() = runCatching {
            val defaults = QuietHours()
            val start = sp.getInt("quiet_start",defaults.start)
            val end = sp.getInt("quiet_end",defaults.end)
            if (start in 0..1439 && end in 0..1439) QuietHours(start,end) else QuietHours(0,0)
        }.getOrDefault(QuietHours(0,0))
        set(value) {
            require(value.start in 0..1439 && value.end in 0..1439)
            sp.edit().putInt("quiet_start",value.start).putInt("quiet_end",value.end).apply()
        }

    fun quietNow() = runCatching { quietHours.active() }.getOrDefault(true)

    internal fun listenQuiet(listener: android.content.SharedPreferences.OnSharedPreferenceChangeListener, register: Boolean) {
        if (register) sp.registerOnSharedPreferenceChangeListener(listener)
        else sp.unregisterOnSharedPreferenceChangeListener(listener)
    }

    internal var feedbackMode: FeedbackMode
        get() = FeedbackMode.entries.find { it.name==sp.getString("feedback_mode",null) } ?: FeedbackMode.Smart
        set(value) = sp.edit().putString("feedback_mode",value.name).apply()

    var reminderVoice: Boolean
        get() = runCatching { sp.getBoolean("reminder_voice",false) }.getOrDefault(false)
        set(value) = sp.edit().putBoolean("reminder_voice",value).apply()

    var hybrid: Boolean
        get() = sp.getBoolean("cloud_review", false)
        set(value) = sp.edit().putBoolean("cloud_review",value).apply()

    var bargeIn: Boolean
        get() = sp.getBoolean("barge_in", true)
        set(value) = sp.edit().putBoolean("barge_in",value).apply()

    private val cipher = DeviceCipher("xiaoji.terms.v1")
    fun terms():Map<String,String> = runCatching {
        val value = sp.getString("terms_v1",null) ?: return emptyMap()
        val json = org.json.JSONObject(cipher.open(android.util.Base64.decode(value,0)).decodeToString())
        json.keys().asSequence().associateWith { json.getString(it) }
    }.getOrDefault(emptyMap())

    fun saveTerms(terms:Map<String,String>):Boolean = runCatching {
        require(terms.size<=100 && terms.all { Terms.rule(it.key,it.value) })
        val bytes = cipher.seal(org.json.JSONObject(terms).toString().encodeToByteArray())
        sp.edit().putString("terms_v1",android.util.Base64.encodeToString(bytes,2)).commit()
    }.getOrDefault(false)

    var followUp: Boolean
        get() = sp.getBoolean("follow_up", true)
        set(value) = sp.edit().putBoolean("follow_up", value).apply()

    var localMemory: Boolean
        get() = sp.getBoolean("local_memory", true)
        set(value) = sp.edit().putBoolean("local_memory", value).apply()

    var apiKey: String
        get() = sp.getString("api_key", "") ?: ""
        set(value) = sp.edit().putString("api_key", value.trim()).apply()

    var baseUrl: String
        get() = sp.getString("base_url", "https://api.deepseek.com") ?: "https://api.deepseek.com"
        set(value) = sp.edit().putString("base_url", value.trim().trimEnd('/')).apply()

    var model: String
        get() {
            val name = sp.getString("model", "").orEmpty().trim()
            return if (baseUrl == "https://api.deepseek.com" && name in setOf("", "deepseek-chat"))
                "deepseek-flash" else name.ifBlank { "deepseek-chat" }
        }
        set(value) = sp.edit().putString("model", value.trim()).apply()

    var aiCategories: Boolean
        get() = sp.getBoolean("ai_categories", false)
        set(value) = sp.edit().putBoolean("ai_categories", value).apply()

    var personalAnswers: Boolean
        get() = sp.getBoolean("personal_answers", false)
        set(value) = sp.edit().putBoolean("personal_answers", value).apply()

    /** 是否念出已保存的内容 */
    var speakContent: Boolean
        get() = sp.getBoolean("speak_content", false)
        set(value) = sp.edit().putBoolean("speak_content", value).apply()

    /** 回答实时问题时是否允许联网搜索 */
    var webSearch: Boolean
        get() = sp.getBoolean("web_search", true)
        set(value) = sp.edit().putBoolean("web_search", value).apply()

    /** 唤醒灵敏度：阈值越低越容易唤醒，0.10 / 0.15 / 0.25 / 0.35 */
    var wakeThreshold: Float
        get() = sp.getFloat("wake_threshold", 0.15f)
        set(value) = sp.edit().putFloat("wake_threshold", value).apply()

    /** 唤醒二次复核：唤醒模型命中后，再用识别模型确认确实说了唤醒词，默认开启 */
    var wakeVerify: Boolean
        get() = sp.getBoolean("wake_verify", true)
        set(value) = sp.edit().putBoolean("wake_verify", value).apply()

    var ttsRate: Float
        get() = sp.getFloat("tts_rate", 1.0f)
        set(value) = sp.edit().putFloat("tts_rate", value).apply()

    /** 服务是否在运行（用于 UI 展示） */
    var serviceRunning: Boolean
        get() = sp.getBoolean("service_running", false)
        set(value) = sp.edit().putBoolean("service_running", value).apply()

    // ---------- 飞书 ----------

    var feishuAppId: String
        get() = sp.getString("feishu_app_id", "") ?: ""
        set(value) = sp.edit().putString("feishu_app_id", value.trim()).apply()

    var feishuAppSecret: String
        get() = sp.getString("feishu_app_secret", "") ?: ""
        set(value) = sp.edit().putString("feishu_app_secret", value.trim()).apply()

    /** 多维表格的 base token（不是 wiki node） */
    var feishuBaseToken: String
        get() = sp.getString("feishu_base_token", "")
            ?: ""
        set(value) = sp.edit().putString("feishu_base_token", value.trim()).apply()

    var feishuTableId: String
        get() = sp.getString("feishu_table_id", "")
            ?: ""
        set(value) = sp.edit().putString("feishu_table_id", value.trim()).apply()

    /** 本地历史记录是否已迁移到飞书 */
    var feishuMigrated: Boolean
        get() = sp.getBoolean("feishu_migrated", false)
        set(value) = sp.edit().putBoolean("feishu_migrated", value).apply()

    val feishuConfigured: Boolean
        get() = feishuAppId.isNotBlank() && feishuAppSecret.isNotBlank() &&
            feishuBaseToken.isNotBlank() && feishuTableId.isNotBlank()
}
