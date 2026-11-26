package com.example

import com.example.data.share.WhatsAppShareHelper
import com.example.data.share.WhatsAppSharePlan
import com.example.data.share.WhatsAppTarget
import com.example.domain.model.AudioAsset
import com.example.domain.model.AudioTrimConfig
import com.example.domain.model.BackgroundColorOption
import com.example.domain.model.CropConfig
import com.example.domain.model.ExportSignature
import com.example.domain.model.ImageAsset
import com.example.domain.model.ProjectState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WhatsAppShareLogicTest {

    @Test
    fun resolveSharePlan_onlyStandardWhatsAppInstalled() {
        val plan = WhatsAppShareHelper.resolveSharePlan(setOf("com.whatsapp"))
        assertEquals(WhatsAppSharePlan.DirectLaunch(WhatsAppTarget.WHATSAPP), plan)
    }

    @Test
    fun resolveSharePlan_onlyWhatsAppBusinessInstalled() {
        val plan = WhatsAppShareHelper.resolveSharePlan(setOf("com.whatsapp.w4b"))
        assertEquals(WhatsAppSharePlan.DirectLaunch(WhatsAppTarget.WHATSAPP_BUSINESS), plan)
    }

    @Test
    fun resolveSharePlan_bothWhatsAppAppsInstalled_promptsChoice() {
        val plan = WhatsAppShareHelper.resolveSharePlan(setOf("com.whatsapp", "com.whatsapp.w4b"))
        assertEquals(
            WhatsAppSharePlan.ChooseBetween(
                listOf(WhatsAppTarget.WHATSAPP, WhatsAppTarget.WHATSAPP_BUSINESS)
            ),
            plan
        )
    }

    @Test
    fun resolveSharePlan_neitherInstalled_fallsBackToSystemChooser() {
        val plan = WhatsAppShareHelper.resolveSharePlan(emptySet())
        assertEquals(WhatsAppSharePlan.FallbackToSystemChooser, plan)
    }

    @Test
    fun exportSignature_invalidatesWhenAnyStickerInputChanges() {
        val baseState = ProjectState(
            imageAsset = ImageAsset(
                localFilePath = "/cache/img1.png",
                displayName = "img1.png",
                mimeType = "image/png",
                width = 512,
                height = 512,
                sizeBytes = 1024,
                isAnimatedGif = false
            ),
            cropConfig = CropConfig(0.5f, 0.5f),
            backgroundColor = BackgroundColorOption.White,
            audioAsset = AudioAsset(
                localFilePath = "/cache/sound1.mp3",
                displayName = "sound1.mp3",
                mimeType = "audio/mpeg",
                durationMs = 8_000L,
                sizeBytes = 2048
            ),
            trimConfig = AudioTrimConfig(startMs = 0L, endMs = 5_000L)
        )

        val baseSig = ExportSignature.fromProjectState(baseState)
        assertEquals(baseSig, ExportSignature.fromProjectState(baseState.copy(isPlayingPreview = true)))

        assertNotEquals(
            baseSig,
            ExportSignature.fromProjectState(baseState.copy(cropConfig = CropConfig(0.2f, 0.5f)))
        )
        assertNotEquals(
            baseSig,
            ExportSignature.fromProjectState(baseState.copy(backgroundColor = BackgroundColorOption.Black))
        )
        assertNotEquals(
            baseSig,
            ExportSignature.fromProjectState(
                baseState.copy(trimConfig = AudioTrimConfig(startMs = 500L, endMs = 5_500L))
            )
        )
        assertNull(ExportSignature.fromProjectState(baseState.copy(audioAsset = null)))
    }
}
