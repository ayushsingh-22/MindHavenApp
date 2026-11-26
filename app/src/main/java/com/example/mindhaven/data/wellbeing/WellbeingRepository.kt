package com.example.mindhaven.data.wellbeing

import com.example.mindhaven.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException

interface WellbeingApi {
    suspend fun request(method: String, path: String, body: JsonObject? = null): JsonObject
}
class WellbeingHttpApi(private val client: OkHttpClient, base: String = BuildConfig.API_BASE_URL): WellbeingApi {
    private val origin = base.toHttpUrl()
    override suspend fun request(method: String, path: String, body: JsonObject?): JsonObject = withContext(Dispatchers.IO) {
        val url = origin.resolve(path) ?: throw IOException("Invalid route")
        val request = Request.Builder().url(url).method(method, body?.toString()?.toRequestBody("application/json".toMediaType())).build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("Request unavailable (${response.code})")
            Json.parseToJsonElement(response.body?.string() ?: "{}").jsonObject
        }
    }
}
data class ContentItem(val id: String, val title: String, val description: String, val type: String,
    val imageUrl: String?, val durationSeconds: Int?, val hasAudio: Boolean)
data class MoodEntry(val id: String, val label: String, val score: Int?, val createdAt: String)
fun payload(vararg values: Pair<String, JsonElement>) = JsonObject(mapOf(*values))
fun String.j() = JsonPrimitive(this)
fun Int.j() = JsonPrimitive(this)
fun Boolean.j() = JsonPrimitive(this)
class WellbeingRepository(private val api: WellbeingApi, private val now: () -> Long = System::currentTimeMillis) {
    private data class Cached(val expires: Long, val items: List<ContentItem>)
    private val cache = mutableMapOf<Pair<String,String?>, Cached>() // Public metadata only, 5 minute expiry.
    private fun item(x: JsonElement): ContentItem = x.jsonObject.let {
        ContentItem(it.getValue("id").jsonPrimitive.content,it.getValue("title").jsonPrimitive.content,
            it["description"]?.jsonPrimitive?.contentOrNull.orEmpty(),it.getValue("type").jsonPrimitive.content,
            it["imageUrl"]?.jsonPrimitive?.contentOrNull,it["durationSeconds"]?.jsonPrimitive?.intOrNull,
            it["hasAudio"]?.jsonPrimitive?.booleanOrNull == true)
    }
    private fun query(path: String, values: Map<String,String?>): String {
        val b=("https://local.invalid"+path).toHttpUrl().newBuilder()
        values.forEach { (k,v) -> if(v!=null) b.addQueryParameter(k,v) }
        val url=b.build(); return url.encodedPath+"?"+url.encodedQuery
    }
    suspend fun catalog(type: String, need: String?, refresh: Boolean = false): List<ContentItem> {
        val key = type to need
        cache[key]?.takeIf { !refresh && it.expires > now() }?.let { return it.items }
        val rows = mutableListOf<ContentItem>(); var cursor: String? = null
        do {
            val page = api.request("GET",query("/api/content",mapOf("type" to type,"need" to need,"limit" to "50","cursor" to cursor)))
            rows += page.getValue("data").jsonArray.map(::item)
            cursor = page["nextCursor"]?.jsonPrimitive?.contentOrNull
        } while (cursor != null)
        cache[key] = Cached(now()+300_000,rows.toList()); return rows
    }
    suspend fun detail(id: String) = item(api.request("GET","/api/content/$id").getValue("data"))
    suspend fun playback(id: String) = api.request("POST","/api/content/$id/playback",payload()).getValue("data").jsonObject.getValue("url").jsonPrimitive.content
    suspend fun start(id: String) = api.request("POST","/api/me/activity-sessions",payload("contentItemId" to id.j())).getValue("data").jsonObject.getValue("id").jsonPrimitive.content
    suspend fun finish(id: String, status: String) { api.request("PATCH","/api/me/activity-sessions/$id",payload("status" to status.j())) }
    suspend fun feedback(id: String, value: String, before: Int?, after: Int?) {
        api.request("POST","/api/me/activity-sessions/$id/feedback",payload("helpfulness" to value.j(),
            "beforeMoodScore" to (before?.j() ?: JsonNull),"afterMoodScore" to (after?.j() ?: JsonNull)))
    }
    suspend fun mood(label: String, score: Int) { api.request("POST","/api/me/mood-checkins",payload("moodLabel" to label.j(),"moodScore" to score.j())) }
    suspend fun history(from: String, to: String): List<MoodEntry> {
        val rows = mutableListOf<MoodEntry>(); var cursor: String? = null
        do {
            val page=api.request("GET",query("/api/me/mood-checkins",mapOf("from" to from,"to" to to,"limit" to "50","cursor" to cursor)))
            rows += page.getValue("data").jsonArray.map { x -> x.jsonObject.let {
                MoodEntry(it.getValue("id").jsonPrimitive.content,it.getValue("moodLabel").jsonPrimitive.content,
                    it["moodScore"]?.jsonPrimitive?.intOrNull,it.getValue("createdAt").jsonPrimitive.content)
            } }
            cursor=page["nextCursor"]?.jsonPrimitive?.contentOrNull
        } while(cursor != null)
        return rows
    }
    suspend fun consent(): Boolean = api.request("GET","/api/me/consents").getValue("data").jsonArray
        .first { it.jsonObject["purpose"]?.jsonPrimitive?.content == "personalized_recommendations" }
        .jsonObject.getValue("granted").jsonPrimitive.boolean
    suspend fun consent(granted: Boolean) {
        api.request("POST","/api/me/consents",payload("purpose" to "personalized_recommendations".j(),
            "granted" to granted.j(),"noticeVersion" to "wellbeing-v1".j()))
    }
}
