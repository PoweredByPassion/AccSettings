package app.owlow.accsettings

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.BatteryManager
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import app.owlow.accsettings.acc.Command
import app.owlow.accsettings.data.ForceStopChargingStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import java.util.Properties

/** Explicit, non-exported receiver. ACC invokes it as root when it pauses charging. */
class ChargeLimitReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (Build.VERSION.SDK_INT >= 33 &&
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                withTimeout(8_000) {
                    delivery.withLock { notifyIfReached(context, intent.getIntExtra(TARGET, 0)) }
                }
            } catch (error: Exception) {
                Log.w("ChargeLimit", "Unable to verify charge limit", error)
            } finally {
                pending.finish()
            }
        }
    }

    private suspend fun notifyIfReached(context: Context, target: Int) {
        val config = Command.getCurrentConfig()
        if (ForceStopChargingStore.from(context).load().active) return
        val battery = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) ?: return
        val scale = battery.getIntExtra(BatteryManager.EXTRA_SCALE, 0)
        val raw = battery.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        if (scale <= 0 || raw !in 0..scale) return
        val level = raw * 100 / scale
        if (!shouldNotify(config, target, level)) return
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        if (Build.VERSION.SDK_INT >= 26) {
            manager.createNotificationChannel(NotificationChannel(
                CHANNEL, context.getString(R.string.notify_limit), NotificationManager.IMPORTANCE_DEFAULT
            ))
        }
        val notification = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_quick_action)
            .setContentTitle(context.getString(R.string.limit_reached))
            .setContentText(context.getString(R.string.limit_level, level))
            .setOnlyAlertOnce(true)
            .setTimeoutAfter(10 * 60_000L)
            .setAutoCancel(true)
            .build()
        manager.notify(ID, notification)
    }

    companion object {
        const val FIELD = "notify_charge_limit"
        const val KEY = Command.PAUSE_COMMAND_KEY
        const val HOOK = "am broadcast --user 0 -n app.owlow.accsettings/.ChargeLimitReceiver"
        private const val TARGET = "target"
        private const val CHANNEL = "charge_limit"
        private const val ID = 4821
        private val delivery = Mutex()

        fun sendCompletion(context: Context, target: Int) {
            context.sendBroadcast(Intent(context, ChargeLimitReceiver::class.java).putExtra(TARGET, target))
        }

        internal fun shouldNotify(config: Properties, target: Int, level: Int): Boolean {
            if (config.getProperty(KEY) != HOOK) return false
            val limit = if (target == 0) config.getProperty("pause_capacity")?.toIntOrNull() else target
            return limit != null && limit in 1..100 && level in limit..100
        }
    }
}
