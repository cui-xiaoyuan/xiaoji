package com.incxy.xiaoji

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * 已绑定并启用过服务时才允许开机恢复，升级安装不会自行开始收音。
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        if (action != Intent.ACTION_BOOT_COMPLETED || !MemoryClient(context).connected) {
            return
        }
        val settings = Settings(context)
        if (!settings.serviceRunning) return
        runCatching { XiaojiService.start(context) }
    }
}
