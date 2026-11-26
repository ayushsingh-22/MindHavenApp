package com.example.mindhaven.ui.theme.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.navigation.NavHostController
import coil.compose.AsyncImage
import com.example.mindhaven.data.wellbeing.ContentItem
import com.example.mindhaven.viewmodel.WellbeingViewModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun mainScreen(navController: NavHostController, vm: WellbeingViewModel = hiltViewModel()) {
    val ui by vm.ui.collectAsState()
    var tab by remember { mutableStateOf("Library") }
    val lifecycle=LocalLifecycleOwner.current
    val currentTab by rememberUpdatedState(tab)
    DisposableEffect(lifecycle) {
        val observer=LifecycleEventObserver { _,event ->
            if(event==Lifecycle.Event.ON_STOP) vm.leave()
            if(event==Lifecycle.Event.ON_RESUME && currentTab=="Privacy & consent") vm.privacy()
        }
        lifecycle.lifecycle.addObserver(observer)
        onDispose { lifecycle.lifecycle.removeObserver(observer); vm.leave() }
    }
    LaunchedEffect(tab) {
        when(tab) { "Library" -> vm.catalog(); "Mood" -> vm.history(); else -> vm.privacy() }
    }
    BackHandler(ui.detail!=null) { vm.closeDetail() }
    Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(horizontal=20.dp)) {
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween) {
            Text("MindHaven",style=MaterialTheme.typography.headlineMedium,modifier=Modifier.padding(vertical=16.dp))
            TextButton(onClick={ vm.leave(); navController.navigate("profile") }) { Text("Account") }
        }
        PrimaryTabRow(selectedTabIndex=listOf("Library","Mood","Privacy & consent").indexOf(tab)) {
            listOf("Library","Mood","Privacy & consent").forEach { name ->
                Tab(selected=tab==name,onClick={vm.leave();tab=name},text={Text(name)})
            }
        }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(16.dp)) {
            Spacer(Modifier.height(4.dp))
            ui.message?.let { Text(it,style=MaterialTheme.typography.bodyMedium) }
            ui.feedbackSession?.let {
                key(it) { FeedbackForm(enabled=ui.feedbackReady && !ui.busy,onSubmit=vm::feedback) }
                if(!ui.feedbackReady) TextButton(onClick=vm::retryFinish) { Text("Confirm session status") }
            }
            when(tab) {
                "Library" -> {
                    if(ui.detail==null) {
                        Text("A little space for yourself",style=MaterialTheme.typography.titleLarge)
                        Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                            listOf("meditation","sleep").forEach { type -> FilterChip(selected=ui.type==type,onClick={vm.catalog(type,ui.need)},label={Text(type.replaceFirstChar { it.uppercase() })}) }
                        }
                        Text("What do you need?",style=MaterialTheme.typography.titleMedium)
                        Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                            listOf(null,"relax","sleep","focus","anxiety","stress","mindfulness").forEach { need ->
                                FilterChip(selected=ui.need==need,onClick={vm.catalog(ui.type,need)},label={Text(need ?: "All")})
                            }
                        }
                        TextButton(onClick={vm.catalog(refresh=true)},enabled=!ui.loading) { Text("Refresh library") }
                        if(ui.loading) LinearProgressIndicator(Modifier.fillMaxWidth())
                        else LibraryItems(ui.items,vm::detail)
                    } else {
                        val item=ui.detail!!
                        TextButton(onClick=vm::closeDetail) { Text("Back to library") }
                        AsyncImage(model=item.imageUrl,contentDescription=item.title,contentScale=ContentScale.Crop,modifier=Modifier.fillMaxWidth().height(200.dp))
                        Text(item.title,style=MaterialTheme.typography.headlineSmall)
                        Text(item.description)
                        item.durationSeconds?.let { Text("$it seconds") }
                        Button(onClick=vm::play,enabled=item.hasAudio && !ui.busy && !ui.playing && ui.feedbackSession==null,modifier=Modifier.fillMaxWidth()) { Text(if(ui.busy) "Starting..." else "Play") }
                        if(ui.playing || ui.busy) OutlinedButton(onClick={vm.finish()},modifier=Modifier.fillMaxWidth()) { Text("Stop") }
                        if(!item.hasAudio) Text("Audio is currently unavailable.")
                    }
                }
                "Mood" -> {
                    Text("How are you feeling?",style=MaterialTheme.typography.titleLarge)
                    Text("Choose a mood")
                    listOf(listOf("calm","happy","sad","anxious","angry"),listOf("tired","stressed","neutral","hopeful","overwhelmed")).forEach { row ->
                        Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                            row.forEach { label -> FilterChip(selected=ui.moodLabel==label,onClick={vm.moodInput(label)},label={Text(label)}) }
                        }
                    }
                    Text("Mood: ${ui.moodScore} / 10")
                    Slider(value=ui.moodScore.toFloat(),onValueChange={vm.moodInput(score=it.toInt())},valueRange=1f..10f,steps=8,enabled=!ui.busy)
                    if(ui.moodDraft) Text("Not saved yet. Kept only in memory until submitted. Closing the app may lose this draft.")
                    Button(onClick=vm::saveMood,enabled=!ui.busy && !ui.moodUncertain,modifier=Modifier.fillMaxWidth()) { Text("Save check-in") }
                    Text("History: last 30 days",style=MaterialTheme.typography.titleMedium)
                    TextButton(onClick=vm::history) { Text("Refresh history") }
                    if(ui.history.isEmpty()) Text("No saved check-ins loaded.")
                    ui.history.forEach { entry ->
                        ListItem(headlineContent={Text(entry.label)},supportingContent={Text(entry.createdAt)},trailingContent={Text(entry.score?.let { "$it / 10" } ?: "")})
                    }
                }
                else -> PrivacyConsentContent(vm)
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}
@Composable
fun LibraryItems(items: List<ContentItem>, onSelect: (ContentItem) -> Unit) {
    if(items.isEmpty()) Text("No activities match these filters. Try another need or refresh.")
    items.forEach { item ->
        ListItem(modifier=Modifier.fillMaxWidth().clickable { onSelect(item) },
            headlineContent={Text(item.title)},supportingContent={Text(item.durationSeconds?.let { "$it seconds" } ?: item.type)},
            leadingContent={AsyncImage(model=item.imageUrl,contentDescription=null,contentScale=ContentScale.Crop,modifier=Modifier.size(64.dp))})
        HorizontalDivider()
    }
}
@Composable
fun FeedbackForm(enabled: Boolean, onSubmit: (String,Int?,Int?) -> Unit) {
    var before by remember { mutableStateOf("") }; var after by remember { mutableStateOf("") }
    Text("Did this help?",style=MaterialTheme.typography.titleLarge)
    Text("Optional mood scores, from 1 to 10")
    OutlinedTextField(value=before,onValueChange={before=it},label={Text("Before mood (optional)")},singleLine=true,enabled=enabled)
    OutlinedTextField(value=after,onValueChange={after=it},label={Text("After mood (optional)")},singleLine=true,enabled=enabled)
    val valid=(before.isBlank() || before.toIntOrNull() in 1..10) && (after.isBlank() || after.toIntOrNull() in 1..10)
    if(!valid) Text("Use a whole number from 1 to 10, or leave blank.")
    Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
        listOf("better","same","worse","skipped").forEach { value ->
            OutlinedButton(onClick={onSubmit(value,before.toIntOrNull(),after.toIntOrNull())},enabled=enabled && valid) { Text(if(value=="skipped") "Skip" else value.replaceFirstChar { it.uppercase() }) }
        }
    }
}

@Composable
fun PrivacyConsentContent(vm: WellbeingViewModel) {
    val ui by vm.ui.collectAsState()
                    Text("Privacy & consent",style=MaterialTheme.typography.titleLarge)
                    Text("Personalized recommendations")
                    Text("Allow MindHaven to use your wellbeing information to suggest activities suited to you. This is optional. You can turn it off at any time.")
                    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween) {
                        Text(when(ui.consent) { true -> "Allowed"; false -> "Not allowed"; null -> "Server state unavailable" })
                        Switch(checked=ui.consent==true,onCheckedChange=vm::consent,enabled=ui.consent!=null && !ui.consentBusy)
                    }
                    TextButton(onClick=vm::privacy,enabled=!ui.consentBusy) { Text("Refresh consent") }
}

@Composable
fun PrivacyConsentScreen(onBack: () -> Unit, vm: WellbeingViewModel = hiltViewModel()) {
    val ui by vm.ui.collectAsState()
    val lifecycle=LocalLifecycleOwner.current
    DisposableEffect(lifecycle) {
        val observer=LifecycleEventObserver { _,event -> if(event==Lifecycle.Event.ON_RESUME) vm.privacy() }
        lifecycle.lifecycle.addObserver(observer)
        onDispose { lifecycle.lifecycle.removeObserver(observer) }
    }
    Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().verticalScroll(rememberScrollState()).padding(20.dp),verticalArrangement=Arrangement.spacedBy(16.dp)) {
        TextButton(onClick=onBack) { Text("Back to account") }
        ui.message?.let { Text(it) }
        PrivacyConsentContent(vm)
    }
}
