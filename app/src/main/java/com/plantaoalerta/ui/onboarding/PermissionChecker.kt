package com.plantaoalerta.ui.onboarding

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.core.content.ContextCompat
import com.plantaoalerta.service.PlantaoAccessibilityService
import com.plantaoalerta.service.PlantaoNotificationListenerService

data class PermissionAuditState(
    val postNotificationsGranted: Boolean,
    val fullScreenIntentGranted: Boolean,
    val exactAlarmGranted: Boolean,
    val notificationListenerGranted: Boolean,
    val accessibilityGranted: Boolean,
    val batteryOptimizationIgnored: Boolean
) {
    val corePermissionsReady: Boolean
        get() = postNotificationsGranted &&
            fullScreenIntentGranted &&
            exactAlarmGranted &&
            notificationListenerGranted

    val completedCount: Int
        get() = listOf(
            postNotificationsGranted,
            fullScreenIntentGranted,
            exactAlarmGranted,
            notificationListenerGranted,
            accessibilityGranted,
            batteryOptimizationIgnored
        ).count { it }
}

object PermissionChecker {

    fun audit(context: Context): PermissionAuditState {
        return PermissionAuditState(
            postNotificationsGranted = hasPostNotifications(context),
            fullScreenIntentGranted = canUseFullScreenIntent(context),
            exactAlarmGranted = canScheduleExactAlarms(context),
            notificationListenerGranted = isNotificationListenerEnabled(context),
            accessibilityGranted = isAccessibilityServiceEnabled(context),
            batteryOptimizationIgnored = isIgnoringBatteryOptimizations(context)
        )
    }

    fun hasPostNotifications(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    fun canUseFullScreenIntent(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            nm?.canUseFullScreenIntent() ?: true
        } else {
            true
        }
    }

    fun canScheduleExactAlarms(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val am = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager
            am?.canScheduleExactAlarms() ?: true
        } else {
            true
        }
    }

    fun isNotificationListenerEnabled(context: Context): Boolean {
        val enabledListeners = Settings.Secure.getString(
            context.contentResolver,
            "enabled_notification_listeners"
        ).orEmpty()
        val expectedComponent = ComponentName(context, PlantaoNotificationListenerService::class.java)
        return enabledListeners.split(':').any { entry ->
            val cn = ComponentName.unflattenFromString(entry)
            cn == expectedComponent || entry.contains(context.packageName)
        }
    }

    fun isAccessibilityServiceEnabled(context: Context): Boolean {
        val enabledServices = Settings.Secure.getString(
            context.contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        ).orEmpty()
        val expectedComponent = ComponentName(context, PlantaoAccessibilityService::class.java)
        return enabledServices.split(':').any { entry ->
            val cn = ComponentName.unflattenFromString(entry)
            cn == expectedComponent
        }
    }

    fun isIgnoringBatteryOptimizations(context: Context): Boolean {
        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return true
        return pm.isIgnoringBatteryOptimizations(context.packageName)
    }

    fun fullScreenIntentSettingsIntent(context: Context): Intent {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT).apply {
                data = Uri.parse("package:${context.packageName}")
            }
        } else {
            appDetailsIntent(context)
        }
    }

    fun exactAlarmSettingsIntent(context: Context): Intent {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM).apply {
                data = Uri.parse("package:${context.packageName}")
            }
        } else {
            appDetailsIntent(context)
        }
    }

    fun notificationListenerIntent(): Intent =
        Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)

    fun accessibilitySettingsIntent(): Intent =
        Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)

    fun batteryOptimizationIntent(context: Context): Intent =
        Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
            data = Uri.parse("package:${context.packageName}")
        }

    fun appDetailsIntent(context: Context): Intent =
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = Uri.parse("package:${context.packageName}")
        }
}
