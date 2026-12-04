package dev.hyprlauncher

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.time.ZonedDateTime

class DeviceSignals(private val context: Context) {
    private val mutableTime = MutableStateFlow(ZonedDateTime.now())
    private val mutableBattery = MutableStateFlow<Int?>(null)
    val time = mutableTime.asStateFlow()
    val battery = mutableBattery.asStateFlow()
    private var observing = false

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) { update(intent) }
    }

    fun setVisible(visible: Boolean) {
        if (visible == observing) return
        observing = visible
        if (!visible) {
            context.unregisterReceiver(receiver)
            return
        }
        mutableTime.value = ZonedDateTime.now()
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_BATTERY_CHANGED)
            addAction(Intent.ACTION_TIME_TICK)
            addAction(Intent.ACTION_TIME_CHANGED)
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
        }
        ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)?.let(::update)
    }

    private fun update(intent: Intent) {
        if (intent.action == Intent.ACTION_BATTERY_CHANGED) {
            val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
            val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
            mutableBattery.value = if (scale > 0 && level in 0..scale) (level.toLong() * 100 / scale).toInt() else null
        } else {
            mutableTime.value = ZonedDateTime.now()
        }
    }
}
