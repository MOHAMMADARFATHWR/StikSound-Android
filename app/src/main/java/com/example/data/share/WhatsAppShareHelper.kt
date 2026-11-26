package com.example.data.share

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build

enum class WhatsAppTarget(val packageName: String) {
    WHATSAPP("com.whatsapp"),
    WHATSAPP_BUSINESS("com.whatsapp.w4b")
}

sealed class WhatsAppSharePlan {
    data class DirectLaunch(val target: WhatsAppTarget) : WhatsAppSharePlan()
    data class ChooseBetween(val targets: List<WhatsAppTarget>) : WhatsAppSharePlan()
    data object FallbackToSystemChooser : WhatsAppSharePlan()
}

sealed class WhatsAppDispatchOutcome {
    data class LaunchedDirect(val target: WhatsAppTarget) : WhatsAppDispatchOutcome()
    data class NeedsAccountChoice(val targets: List<WhatsAppTarget>, val videoUri: Uri) : WhatsAppDispatchOutcome()
    data object LaunchedFallbackChooser : WhatsAppDispatchOutcome()
    data class Failed(val message: String) : WhatsAppDispatchOutcome()
}

/**
 * Handles direct MP4 video+audio sharing to WhatsApp and WhatsApp Business with proper
 * ClipData URI read grants and graceful fallback to the standard Android Share sheet.
 */
object WhatsAppShareHelper {

    /**
     * Pure deterministic resolution logic for unit testing and runtime dispatch.
     */
    fun resolveSharePlan(installedPackages: Set<String>): WhatsAppSharePlan {
        val available = WhatsAppTarget.entries.filter { it.packageName in installedPackages }
        return when {
            available.size == 1 -> WhatsAppSharePlan.DirectLaunch(available.first())
            available.size > 1 -> WhatsAppSharePlan.ChooseBetween(available)
            else -> WhatsAppSharePlan.FallbackToSystemChooser
        }
    }

    fun getInstalledWhatsAppTargets(context: Context): Set<String> {
        val pm = context.packageManager
        return WhatsAppTarget.entries
            .map { it.packageName }
            .filter { pkg -> isPackageInstalled(pm, pkg) }
            .toSet()
    }

    /**
     * Evaluates installed WhatsApp apps and either launches directly, launches the Android fallback
     * share chooser, or requests UI account disambiguation when both WhatsApp and Business exist.
     */
    fun dispatchSmartWhatsAppShare(context: Context, videoUri: Uri): WhatsAppDispatchOutcome {
        val installed = getInstalledWhatsAppTargets(context)
        return when (val plan = resolveSharePlan(installed)) {
            is WhatsAppSharePlan.DirectLaunch -> {
                launchForTarget(context, videoUri, plan.target)
            }
            is WhatsAppSharePlan.ChooseBetween -> {
                WhatsAppDispatchOutcome.NeedsAccountChoice(plan.targets, videoUri)
            }
            WhatsAppSharePlan.FallbackToSystemChooser -> {
                launchSystemChooser(context, videoUri)
            }
        }
    }

    fun launchForTarget(
        context: Context,
        videoUri: Uri,
        target: WhatsAppTarget
    ): WhatsAppDispatchOutcome {
        val intent = buildVideoShareIntent(videoUri, target.packageName)
        return try {
            context.startActivity(intent)
            WhatsAppDispatchOutcome.LaunchedDirect(target)
        } catch (_: Exception) {
            // If direct package launch fails unexpectedly, fall back gracefully to system chooser
            launchSystemChooser(context, videoUri)
        }
    }

    fun launchSystemChooser(
        context: Context,
        videoUri: Uri,
        chooserTitle: String = "Share Sound Sticker (MP4 with Audio)"
    ): WhatsAppDispatchOutcome {
        val sendIntent = buildVideoShareIntent(videoUri, targetPackage = null)
        val chooser = Intent.createChooser(sendIntent, chooserTitle).apply {
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            if (context !is android.app.Activity) {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        }
        return try {
            context.startActivity(chooser)
            WhatsAppDispatchOutcome.LaunchedFallbackChooser
        } catch (e: Exception) {
            WhatsAppDispatchOutcome.Failed(e.message ?: "Unable to open share sheet.")
        }
    }

    fun buildVideoShareIntent(videoUri: Uri, targetPackage: String?): Intent {
        return Intent(Intent.ACTION_SEND).apply {
            type = "video/mp4"
            putExtra(Intent.EXTRA_STREAM, videoUri)
            // ClipData ensures read URI permissions propagate reliably across Android 7-16
            clipData = ClipData.newRawUri("Sound Sticker", videoUri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            if (!targetPackage.isNullOrBlank()) {
                setPackage(targetPackage)
            }
        }
    }

    private fun isPackageInstalled(pm: PackageManager, packageName: String): Boolean {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageInfo(packageName, PackageManager.PackageInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageInfo(packageName, 0)
            }
            true
        } catch (_: PackageManager.NameNotFoundException) {
            false
        }
    }
}
