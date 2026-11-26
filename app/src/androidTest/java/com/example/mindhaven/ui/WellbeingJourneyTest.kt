package com.example.mindhaven.ui

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.lifecycle.ViewModelStore
import androidx.navigation.compose.rememberNavController
import androidx.test.core.app.ApplicationProvider
import com.example.mindhaven.data.wellbeing.*
import com.example.mindhaven.service.WellbeingMediaPlayer
import com.example.mindhaven.ui.theme.screens.mainScreen
import com.example.mindhaven.viewmodel.WellbeingViewModel
import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import org.junit.*
import org.junit.Assert.*
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CopyOnWriteArrayList

/** Full screen journeys with real Media3 decoding and a deterministic API test double. No user data or database. */
class WellbeingJourneyTest {
    @get:Rule val compose=createComposeRule()
    private val context=ApplicationProvider.getApplicationContext<Context>()
    private lateinit var scope: CoroutineScope
    private lateinit var vm: WellbeingViewModel
    private lateinit var api: JourneyApi
    private val store=ViewModelStore()
    private lateinit var audio: File
    private class JourneyApi(val audioUri: String): WellbeingApi {
        val calls=CopyOnWriteArrayList<Triple<String,String,JsonObject?>>()
        var offline=false
        var granted=false
        var savedMood: String?=null
        private val item=payload("id" to "fixture".j(),"title" to "Quiet fixture".j(),"type" to "meditation".j(),
            "description" to "Test audio".j(),"hasAudio" to true.j(),"durationSeconds" to 1.j(),"imageUrl" to JsonNull)
        override suspend fun request(method:String,path:String,body:JsonObject?):JsonObject {
            calls+=Triple(method,path,body)
            if(offline) throw IOException("Simulated offline")
            val data: JsonElement=when {
                path.startsWith("/api/content?") -> JsonArray(listOf(item))
                path.endsWith("/playback") -> payload("url" to audioUri.j())
                path=="/api/content/fixture" -> item
                path=="/api/me/activity-sessions" -> payload("id" to "session".j())
                path=="/api/me/mood-checkins" && method=="POST" -> {savedMood=body!!.getValue("moodLabel").jsonPrimitive.content;payload()}
                path.startsWith("/api/me/mood-checkins?") -> JsonArray(savedMood?.let { listOf(payload("id" to "mood".j(),"moodLabel" to it.j(),"moodScore" to 5.j(),"createdAt" to "2026-11-07T00:00:00Z".j())) } ?: emptyList())
                path.endsWith("/consents") -> {
                    if(method=="POST") {granted=body!!.getValue("granted").jsonPrimitive.boolean;payload()}
                    else JsonArray(listOf(payload("purpose" to "personalized_recommendations".j(),"granted" to granted.j())))
                }
                else -> payload()
            }
            return payload("data" to data,"nextCursor" to JsonNull)
        }
    }
    private fun wav(seconds:Int):File {
        val size=8000*2*seconds
        val buffer=ByteBuffer.allocate(44+size).order(ByteOrder.LITTLE_ENDIAN)
        buffer.put("RIFF".toByteArray()).putInt(36+size).put("WAVEfmt ".toByteArray()).putInt(16)
            .putShort(1).putShort(1).putInt(8000).putInt(16000).putShort(2).putShort(16)
            .put("data".toByteArray()).putInt(size)
        return File(context.cacheDir,"wellbeing-journey.wav").apply {writeBytes(buffer.array())}
    }
    private fun launch(seconds:Int=1) {
        audio=wav(seconds);api=JourneyApi(audio.toURI().toString())
        scope=CoroutineScope(SupervisorJob()+Dispatchers.Main.immediate)
        vm=WellbeingViewModel(WellbeingRepository(api),WellbeingMediaPlayer(context),scope);store.put("journey",vm)
        compose.setContent {MaterialTheme {mainScreen(rememberNavController(),vm)}}
        compose.waitUntil(10000) {vm.ui.value.items.isNotEmpty()}
    }
    @After fun cleanup() {
        if(::vm.isInitialized) compose.runOnIdle {store.clear()}
        if(::scope.isInitialized) scope.cancel()
        if(::audio.isInitialized) audio.delete()
    }
    private fun capture(name: String) {
        val bitmap=compose.onRoot().captureToImage().asAndroidBitmap()
        val folder=File(context.getExternalFilesDir(null),"wellbeing-qa").apply {mkdirs()}
        File(folder,"$name.png").outputStream().use {bitmap.compress(Bitmap.CompressFormat.PNG,100,it)}
    }
    private fun openAndPlay() {
        compose.onNodeWithText("Quiet fixture").performScrollTo().performClick()
        compose.onNodeWithText("Play").performScrollTo().performClick()
    }
    @Test fun realPlaybackNaturalEndAndFeedback() {
        launch();openAndPlay()
        compose.waitUntil(20000) {vm.ui.value.feedbackReady}
        capture("feedback-natural")
        assertEquals("completed",api.calls.last {it.first=="PATCH"}.third!!.getValue("status").jsonPrimitive.content)
        compose.onNodeWithText("Better").performScrollTo().performClick()
        compose.waitUntil(5000) {vm.ui.value.feedbackSession==null}
        assertEquals("better",api.calls.last {it.second.endsWith("/feedback")}.third!!.getValue("helpfulness").jsonPrimitive.content)
        assertEquals(1,api.calls.count {it.second=="/api/me/activity-sessions"})
    }
    @Test fun realPlaybackStopEarlyAndSkip() {
        launch(30);openAndPlay()
        compose.waitUntil(10000) {vm.ui.value.playing}
        compose.onNodeWithText("Stop").performScrollTo().performClick()
        compose.waitUntil(10000) {vm.ui.value.feedbackReady}
        assertEquals("abandoned",api.calls.last {it.first=="PATCH"}.third!!.getValue("status").jsonPrimitive.content)
        compose.onNodeWithText("Skip").performScrollTo().performClick()
        compose.waitUntil(5000) {vm.ui.value.feedbackSession==null}
        assertEquals("skipped",api.calls.last {it.second.endsWith("/feedback")}.third!!.getValue("helpfulness").jsonPrimitive.content)
    }
    @Test fun moodSaveHistoryAndOfflineDraftNoReplay() {
        launch();compose.onNodeWithText("Mood",useUnmergedTree=true).performClick()
        compose.onNodeWithText("calm").performScrollTo().performClick()
        compose.onNodeWithText("Save check-in").performScrollTo().performClick()
        compose.waitUntil(5000) {vm.ui.value.history.isNotEmpty()}
        assertEquals("calm",vm.ui.value.history.single().label)
        compose.runOnIdle {api.offline=true}
        compose.onNodeWithText("sad").performScrollTo().performClick()
        compose.onNodeWithText("Save check-in").performScrollTo().performClick()
        compose.waitUntil(5000) {vm.ui.value.moodUncertain}
        compose.onNodeWithText("Not saved yet. Kept only in memory until submitted. Closing the app may lose this draft.").assertExists()
        capture("mood-offline")
        val posts=api.calls.count {it.first=="POST" && it.second.endsWith("mood-checkins")}
        compose.runOnIdle {api.offline=false}
        compose.onNodeWithText("Refresh history").performScrollTo().performClick()
        compose.waitForIdle()
        assertEquals(posts,api.calls.count {it.first=="POST" && it.second.endsWith("mood-checkins")})
        assertEquals("sad",vm.ui.value.moodLabel)
    }
    @Test fun consentUsesServerOnReopen() {
        launch();compose.onNodeWithText("Privacy & consent",useUnmergedTree=true).performClick()
        compose.waitUntil(5000) {vm.ui.value.consent!=null}
        compose.onNode(isToggleable()).performClick()
        compose.waitUntil(5000) {vm.ui.value.consent==true && !vm.ui.value.consentBusy}
        compose.onNodeWithText("Mood",useUnmergedTree=true).performClick()
        compose.runOnIdle {api.granted=false}
        compose.onNodeWithText("Privacy & consent",useUnmergedTree=true).performClick()
        compose.waitUntil(5000) {vm.ui.value.consent==false && !vm.ui.value.consentBusy}
        capture("consent")
        assertFalse(api.granted)
    }
}
