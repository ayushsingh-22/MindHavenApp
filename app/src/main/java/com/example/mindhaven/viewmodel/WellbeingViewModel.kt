package com.example.mindhaven.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.mindhaven.data.wellbeing.*
import com.example.mindhaven.model.ApplicationScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.time.LocalDate
import javax.inject.Inject

interface WellbeingPlayer {
    var onEnd: (() -> Unit)?
    var onError: (() -> Unit)?
    suspend fun play(url: String, title: String)
    fun stop()
    fun release()
}
data class WellbeingUi(
    val type: String = "meditation", val need: String? = null,
    val items: List<ContentItem> = emptyList(), val detail: ContentItem? = null,
    val loading: Boolean = false, val busy: Boolean = false, val playing: Boolean = false,
    val feedbackSession: String? = null, val feedbackReady: Boolean = false,
    val message: String? = null, val history: List<MoodEntry> = emptyList(),
    val moodLabel: String = "neutral", val moodScore: Int = 5, val moodDraft: Boolean = false,
    val moodUncertain: Boolean = false, val consent: Boolean? = null, val consentBusy: Boolean = false
)
@HiltViewModel
class WellbeingViewModel @Inject constructor(
    private val repository: WellbeingRepository, private val player: WellbeingPlayer,
    @ApplicationScope private val cleanupScope: CoroutineScope
): ViewModel() {
    private val state = MutableStateFlow(WellbeingUi())
    val ui = state.asStateFlow()
    private var loadJob: Job? = null
    private var session: String? = null
    private var starting = false
    private var generation = 0
    private var terminalStatus = "abandoned"
    init {
        player.onEnd = { finish("completed") }
        player.onError = { finish("abandoned"); update { copy(message="Playback stopped. Please check your connection.") } }
    }
    private fun update(f: WellbeingUi.() -> WellbeingUi) { state.update { it.f() } }
    fun catalog(type: String = ui.value.type, need: String? = ui.value.need, refresh: Boolean = false) {
        loadJob?.cancel()
        update { copy(type=type,need=need,loading=true,items=emptyList(),message=null) }
        loadJob=viewModelScope.launch {
            try { val rows=repository.catalog(type,need,refresh); update { copy(items=rows,loading=false) } }
            catch(e: CancellationException) { throw e }
            catch(_: Exception) { update { copy(loading=false,message="Library unavailable. Check your connection and refresh.") } }
        }
    }
    fun detail(item: ContentItem) {
        if(ui.value.busy || ui.value.playing || ui.value.feedbackSession!=null) return
        update { copy(detail=item,message=null) }
        viewModelScope.launch {
            try { val latest=repository.detail(item.id); if(ui.value.detail?.id==item.id) update { copy(detail=latest) } }
            catch(_: Exception) { update { copy(message="Showing catalog details. Connect to play.") } }
        }
    }
    fun closeDetail() { leave(); update { copy(detail=null) } }
    fun play() {
        val item=ui.value.detail ?: return
        if(starting || ui.value.busy || ui.value.playing || ui.value.feedbackSession!=null) return
        starting=true
        val attempt=++generation
        update { copy(busy=true,message=null) }
        viewModelScope.launch {
            var created: String? = null
            try {
                val url=repository.playback(item.id) // Never stored in UI, metadata cache or disk.
                if(attempt!=generation) return@launch
                created=repository.start(item.id) // A single attempt; ambiguous creates are never replayed.
                if(attempt!=generation) { cleanupScope.launch { runCatching { repository.finish(created,"abandoned") } }; return@launch }
                session=created
                player.play(url,item.title)
                if(attempt==generation) update { copy(playing=true) }
            } catch(e: CancellationException) { created?.let { id -> cleanupScope.launch { runCatching { repository.finish(id,"abandoned") } } }; throw e }
            catch(_: Exception) {
                if(session!=null) finish("abandoned")
                update { copy(message="Could not start playback. A session request may have reached the server. It will not be retried automatically.") }
            } finally { starting=false; update { copy(busy=false) } }
        }
    }
    fun finish(status: String = "abandoned") {
        generation++
        player.stop()
        val id=session; session=null
        update { copy(playing=false,busy=false) }
        if(id==null) return
        terminalStatus=status
        update { copy(feedbackSession=id,feedbackReady=false) }
        cleanupScope.launch {
            try { repository.finish(id,status); update { copy(feedbackReady=true) } }
            catch(_: Exception) { update { copy(message="Session update not confirmed. Reconnect and confirm it before sending feedback.") } }
        }
    }
    fun retryFinish() {
        val id=ui.value.feedbackSession ?: return
        cleanupScope.launch {
            try {
                repository.finish(id,terminalStatus)
                update { copy(feedbackReady=true,message=null) }
            } catch(_: Exception) { update { copy(message="Session update still unavailable.") } }
        }
    }
    fun feedback(value: String, before: Int?, after: Int?) {
        val id=ui.value.feedbackSession ?: return
        if(!ui.value.feedbackReady || ui.value.busy) return
        if(value !in listOf("better","same","worse","skipped") || listOfNotNull(before,after).any { it !in 1..10 }) return
        update { copy(busy=true) }
        viewModelScope.launch {
            try { repository.feedback(id,value,before,after); update { copy(feedbackSession=null,feedbackReady=false,message="Thank you. Feedback saved.") } }
            catch(_: Exception) { update { copy(message="Feedback not confirmed. You can try the same response again.") } }
            finally { update { copy(busy=false) } }
        }
    }
    fun leave() { if(session!=null || starting) finish() }
    fun moodInput(label: String = ui.value.moodLabel, score: Int = ui.value.moodScore) {
        update { copy(moodLabel=label,moodScore=score,moodDraft=true,moodUncertain=false,message=null) }
    }
    fun saveMood() {
        if(ui.value.busy || ui.value.moodUncertain) return
        val label=ui.value.moodLabel; val score=ui.value.moodScore
        update { copy(busy=true) }
        viewModelScope.launch {
            try { repository.mood(label,score); update { copy(moodDraft=false,message="Check-in saved.") }; history() }
            catch(_: Exception) { update { copy(moodDraft=true,moodUncertain=true,message="Not saved yet. The result is unconfirmed. Check history after reconnecting before entering a new check-in. This draft is only in memory and is lost when this screen closes.") } }
            finally { update { copy(busy=false) } }
        }
    }
    fun history() {
        viewModelScope.launch {
            try { val today=LocalDate.now(); val rows=repository.history(today.minusDays(30).toString(),today.toString()); update { copy(history=rows) } }
            catch(_: Exception) { update { copy(message="History unavailable offline. Any unsent draft is only in memory.") } }
        }
    }
    fun privacy() {
        update { copy(consent=null,consentBusy=true,message=null) }
        viewModelScope.launch {
            try { val granted=repository.consent(); update { copy(consent=granted) } }
            catch(_: Exception) { update { copy(message="Cannot read consent. Connect and refresh before changing it.") } }
            finally { update { copy(consentBusy=false) } }
        }
    }
    fun consent(granted: Boolean) {
        if(ui.value.consent==null || ui.value.consentBusy) return
        update { copy(consentBusy=true) }
        viewModelScope.launch {
            try { repository.consent(granted) }
            catch(_: Exception) { update { copy(message="Change not confirmed. Refresh to see the server state.") } }
            finally {
                try { val current=repository.consent(); update { copy(consent=current) } }
                catch(_: Exception) { update { copy(consent=null,message="Consent state unavailable. Please refresh.") } }
                update { copy(consentBusy=false) }
            }
        }
    }
    override fun onCleared() { leave(); player.release(); super.onCleared() }
}
