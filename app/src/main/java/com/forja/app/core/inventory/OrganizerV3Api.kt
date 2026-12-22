package com.forja.app.core.inventory

import com.forja.app.BuildConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Clientul pentru rutele Inventar AI v3 de pe forja-api:
 * - POST /v1/organize/classify (Gemini 3.8 Flash — clasificare semantică per element pe WhatsApp, Capturi & Best-Shot)
 * - POST /v1/organize/plan (Gemini 3.1 Pro → 3.8 Flash — arhitectură globală de dosare cu instrucțiune utilizator)
 * - POST /v1/organize/refine (Gemini 3.1 Pro → 3.8 Flash — ajustare rapidă a planului fără re-trimiterea pozelor)
 */
internal object OrganizerV3Api {

    @Serializable
    data class ClassifyItemIn(
        val id: String,
        val kind: String = "photo",
        val name: String = "",
        val bucket: String = "",
        val takenAt: Long? = null,
        val loc: String? = null,
        val burstGroup: String? = null,
        val localScore: Int? = null,
        val hints: List<String> = emptyList(),
        val text: String? = null,
        val thumb: String? = null
    )

    @Serializable
    data class ClassifyRequest(val items: List<ClassifyItemIn>, val userPrompt: String = "")

    @Serializable
    data class ClassifyItemOut(
        val id: String = "",
        val semanticTag: String = "Diverse",
        val title: String = "",
        val suggestedFolder: String = "Diverse",
        val action: String = "keep",
        val reason: String = "",
        val confidence: String = "medie"
    )

    @Serializable
    data class BestShotOut(
        val burstGroup: String = "",
        val keepId: String = "",
        val reason: String = ""
    )

    @Serializable
    data class ClassifyResponse(
        val items: List<ClassifyItemOut> = emptyList(),
        val bestShots: List<BestShotOut> = emptyList(),
        val provider: String = "",
        val model: String = ""
    )

    @Serializable
    data class PlanGroupIn(
        val id: String,
        val count: Int,
        val bytes: Long = 0L,
        val period: String? = null,
        val loc: String? = null,
        val semanticTag: String = "Diverse",
        val defaultName: String = "Diverse",
        val canTrash: Boolean = false,
        val sampleTitles: List<String> = emptyList()
    )

    @Serializable
    data class PlanRequest(
        val groups: List<PlanGroupIn>,
        val userPrompt: String = "",
        val kind: String = "photos"
    )

    @Serializable
    data class PlanFolderDto(
        val id: String = "",
        val name: String = "",
        val badge: String = "",
        val category: String = "",
        val action: String = "keep",
        val rationale: String = "",
        val groupIds: List<String> = emptyList(),
        val count: Int = 0,
        val bytes: Long = 0L
    )

    @Serializable
    data class PlanResponse(
        val folders: List<PlanFolderDto> = emptyList(),
        val summary: String = "",
        val appliedInstruction: String = "",
        val provider: String = "",
        val model: String = ""
    )

    @Serializable
    data class RefineRequest(
        val groups: List<PlanGroupIn>,
        val folders: List<PlanFolderDto>,
        val instruction: String,
        val kind: String = "photos"
    )

    sealed class Outcome<out T> {
        data class Ok<T>(val data: T) : Outcome<T>()
        data class Fail(val code: Int, val message: String) : Outcome<Nothing>()
    }

    private val JSON_TYPE = "application/json".toMediaType()
    private val json = Json { ignoreUnknownKeys = true; isLenient = true; encodeDefaults = true; explicitNulls = false; coerceInputValues = true }

    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .writeTimeout(45, TimeUnit.SECONDS)
            .readTimeout(75, TimeUnit.SECONDS)
            .callTimeout(90, TimeUnit.SECONDS)
            .build()
    }

    private fun endpoint(path: String): String = BuildConfig.FORJA_API_URL.trimEnd('/') + path

    suspend fun classify(auth: String, items: List<ClassifyItemIn>, userPrompt: String = ""): Outcome<ClassifyResponse> =
        postJson(auth, "/v1/organize/classify", json.encodeToString(ClassifyRequest.serializer(), ClassifyRequest(items, userPrompt))) {
            json.decodeFromString(ClassifyResponse.serializer(), it)
        }

    suspend fun plan(auth: String, groups: List<PlanGroupIn>, userPrompt: String = "", kind: String = "photos"): Outcome<PlanResponse> =
        postJson(auth, "/v1/organize/plan", json.encodeToString(PlanRequest.serializer(), PlanRequest(groups, userPrompt, kind))) {
            json.decodeFromString(PlanResponse.serializer(), it)
        }

    suspend fun refine(
        auth: String,
        groups: List<PlanGroupIn>,
        folders: List<PlanFolderDto>,
        instruction: String,
        kind: String = "photos"
    ): Outcome<PlanResponse> =
        postJson(auth, "/v1/organize/refine", json.encodeToString(RefineRequest.serializer(), RefineRequest(groups, folders, instruction, kind))) {
            json.decodeFromString(PlanResponse.serializer(), it)
        }

    private suspend fun <T> postJson(auth: String, path: String, body: String, decode: (String) -> T): Outcome<T> = withContext(Dispatchers.IO) {
        val req = Request.Builder()
            .url(endpoint(path))
            .header("Authorization", auth)
            .post(body.toRequestBody(JSON_TYPE))
            .build()
        try {
            client.newCall(req).await().use { resp ->
                val text = try { resp.body?.string() ?: "" } catch (_: Exception) { "" }
                if (!resp.isSuccessful) {
                    val err = try { json.parseToJsonElement(text).jsonObject["error"]?.jsonPrimitive?.contentOrNull } catch (_: Exception) { null }
                    return@withContext Outcome.Fail(resp.code, err ?: "Serverul FORJA a răspuns cu ${resp.code}.")
                }
                try {
                    Outcome.Ok(decode(text))
                } catch (_: Exception) {
                    Outcome.Fail(0, "Răspuns ilizibil de la server.")
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Outcome.Fail(0, "Serverul nu răspunde acum.")
        }
    }

    private suspend fun Call.await(): Response = suspendCancellableCoroutine { cont ->
        enqueue(object : Callback {
            override fun onResponse(call: Call, response: Response) {
                if (cont.isActive) cont.resume(response) else response.close()
            }
            override fun onFailure(call: Call, e: IOException) {
                if (cont.isActive) cont.resumeWithException(e)
            }
        })
        cont.invokeOnCancellation { this@await.cancel() }
    }
}
