package com.example.mindhaven.viewmodel

import com.example.mindhaven.data.wellbeing.*
import kotlinx.coroutines.*
import kotlinx.coroutines.test.*
import kotlinx.serialization.json.*
import org.junit.*
import org.junit.Assert.*
import java.io.IOException

@OptIn(ExperimentalCoroutinesApi::class)
class WellbeingViewModelTest {
    private val dispatcher=StandardTestDispatcher()
    private lateinit var api: FakeApi
    private lateinit var player: FakePlayer
    private lateinit var vm: WellbeingViewModel
    private lateinit var scope: CoroutineScope
    private lateinit var repo: WellbeingRepository
    private var time=0L
    private val item=ContentItem("content","Quiet","A pause","meditation",null,3,true)
    private class FakePlayer: WellbeingPlayer {
        override var onEnd: (() -> Unit)?=null
        override var onError: (() -> Unit)?=null
        var plays=0;var stops=0
        override suspend fun play(url:String,title:String) { plays++ }
        override fun stop() { stops++ }
        override fun release() {}
    }
    private class FakeApi: WellbeingApi {
        val calls=mutableListOf<Triple<String,String,JsonObject?>>()
        var fail: String?=null; var granted=false
        var gate: CompletableDeferred<Unit>?=null
        override suspend fun request(method:String,path:String,body:JsonObject?):JsonObject {
            calls+=Triple(method,path,body)
            if(fail!=null && path.contains(fail!!)) throw IOException()
            val data=when {
                path.contains("playback") -> "{\"url\":\"https://media.invalid/tone.wav\"}"
                path=="/api/me/activity-sessions" -> { gate?.await(); "{\"id\":\"session\"}" }
                path.contains("consents") -> {
                    if(method=="POST") { granted=body!!.getValue("granted").jsonPrimitive.boolean; "{}" }
                    else "[{\"purpose\":\"personalized_recommendations\",\"granted\":$granted}]"
                }
                path.startsWith("/api/content?") -> "[{\"id\":\"content\",\"title\":\"Quiet\",\"type\":\"meditation\",\"hasAudio\":true}]"
                path=="/api/content/content" -> "{\"id\":\"content\",\"title\":\"Quiet\",\"type\":\"meditation\",\"hasAudio\":true}"
                path.contains("mood-checkins?") -> "[{\"id\":\"mood\",\"moodLabel\":\"calm\",\"moodScore\":7,\"createdAt\":\"2026-11-06T00:00:00Z\"}]"
                else -> "{}"
            }
            return Json.parseToJsonElement("{\"data\":$data,\"nextCursor\":null}").jsonObject
        }
    }
    @Before fun setup() {
        Dispatchers.setMain(dispatcher);api=FakeApi();player=FakePlayer();time=0
        scope=CoroutineScope(SupervisorJob()+dispatcher);repo=WellbeingRepository(api) {time};vm=WellbeingViewModel(repo,player,scope)
    }
    @After fun cleanup() { scope.cancel(); Dispatchers.resetMain() }
    @Test fun catalogFiltersAndExpiry()=runTest(dispatcher) {
        vm.catalog("sleep","relax");runCurrent();assertEquals(1,vm.ui.value.items.size)
        assertTrue(api.calls.last().second.contains("type=sleep"));assertTrue(api.calls.last().second.contains("need=relax"))
        vm.catalog("sleep","relax");runCurrent();assertEquals(1,api.calls.size)
        time=300_001;vm.catalog("sleep","relax");runCurrent();assertEquals(2,api.calls.size)
        vm.catalog("meditation",null);runCurrent();assertFalse(api.calls.last().second.contains("need="))
    }
    private fun select() { vm.detail(item) }
    @Test fun playbackCompletesThenFeedback()=runTest(dispatcher) {
        select();runCurrent();vm.play();runCurrent();assertTrue(vm.ui.value.playing);assertEquals(1,player.plays)
        assertEquals(listOf("/api/content/content/playback","/api/me/activity-sessions"),api.calls.takeLast(2).map {it.second})
        player.onEnd!!.invoke();runCurrent();assertFalse(vm.ui.value.playing);assertTrue(vm.ui.value.feedbackReady)
        assertEquals("completed",api.calls.last().third!!.getValue("status").jsonPrimitive.content)
        vm.feedback("better",4,7);runCurrent();assertNull(vm.ui.value.feedbackSession)
        assertEquals(7,api.calls.last().third!!.getValue("afterMoodScore").jsonPrimitive.int)
    }
    @Test fun stopAbandonsOnceAndSkip()=runTest(dispatcher) {
        select();runCurrent();vm.play();runCurrent();vm.finish();vm.finish();runCurrent()
        assertEquals(1,api.calls.count {it.first=="PATCH"});assertEquals("abandoned",api.calls.last().third!!.getValue("status").jsonPrimitive.content)
        vm.feedback("skipped",null,null);runCurrent();assertEquals("skipped",api.calls.last().third!!.getValue("helpfulness").jsonPrimitive.content)
    }
    @Test fun leaveWhileCreatingAbandonsWithoutPlaying()=runTest(dispatcher) {
        select();runCurrent();api.gate=CompletableDeferred();vm.play();runCurrent();vm.leave();api.gate!!.complete(Unit);runCurrent()
        assertEquals(0,player.plays);assertEquals(1,api.calls.count {it.second=="/api/me/activity-sessions"});assertEquals(1,api.calls.count {it.first=="PATCH"})
    }
    @Test fun ambiguousCreateIsNotReplayed()=runTest(dispatcher) {
        select();runCurrent();api.fail="activity-sessions";vm.play();runCurrent();advanceTimeBy(10000);runCurrent()
        assertEquals(1,api.calls.count {it.second=="/api/me/activity-sessions"});assertEquals(0,player.plays);assertFalse(vm.ui.value.busy)
    }
    @Test fun playbackFailureDoesNotCreateSession()=runTest(dispatcher) {
        select();runCurrent();api.fail="playback";vm.play();runCurrent();assertFalse(api.calls.any {it.second=="/api/me/activity-sessions"})
    }
    @Test fun failedCompletionKeepsTerminalStatusForExplicitRetry()=runTest(dispatcher) {
        select();runCurrent();vm.play();runCurrent();api.fail="activity-sessions/";player.onEnd!!.invoke();runCurrent()
        assertFalse(vm.ui.value.feedbackReady);vm.feedback("same",null,null);runCurrent();assertFalse(api.calls.any {it.second.endsWith("/feedback")})
        api.fail=null;vm.retryFinish();runCurrent();assertTrue(vm.ui.value.feedbackReady);assertEquals("completed",api.calls.last().third!!.getValue("status").jsonPrimitive.content)
    }
    @Test fun moodSuccessAndHistory()=runTest(dispatcher) {
        vm.moodInput("calm",7);vm.saveMood();runCurrent();assertFalse(vm.ui.value.moodDraft);assertEquals("calm",vm.ui.value.history.single().label)
    }
    @Test fun offlineMoodStaysInMemoryWithoutAutomaticReplay()=runTest(dispatcher) {
        api.fail="mood-checkins";vm.moodInput("sad",3);vm.saveMood();runCurrent();assertTrue(vm.ui.value.moodDraft);assertTrue(vm.ui.value.moodUncertain)
        assertTrue(vm.ui.value.message!!.contains("Not saved yet"));api.fail=null;advanceTimeBy(10000);runCurrent();vm.saveMood();runCurrent()
        assertEquals(1,api.calls.count {it.first=="POST"});assertEquals("sad",vm.ui.value.moodLabel)
    }
    @Test fun consentRefreshesAndFailureDoesNotShowOptimisticState()=runTest(dispatcher) {
        vm.privacy();runCurrent();assertEquals(false,vm.ui.value.consent);vm.consent(true);runCurrent();assertEquals(true,vm.ui.value.consent)
        api.granted=false;vm.privacy();runCurrent();assertEquals(false,vm.ui.value.consent)
        api.fail="consents";vm.consent(true);runCurrent();assertNull(vm.ui.value.consent);assertFalse(vm.ui.value.consentBusy)
    }
    @Test fun feedbackValidationAndFailure()=runTest(dispatcher) {
        select();runCurrent();vm.play();runCurrent();vm.finish();runCurrent();val count=api.calls.size
        vm.feedback("better",0,11);runCurrent();assertEquals(count,api.calls.size)
        api.fail="feedback";vm.feedback("worse",5,3);runCurrent();assertEquals("session",vm.ui.value.feedbackSession);assertFalse(vm.ui.value.busy)
    }
}
