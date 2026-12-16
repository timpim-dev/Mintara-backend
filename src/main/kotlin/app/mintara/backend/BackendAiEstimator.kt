package app.mintara.backend

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration

internal object BackendAiEstimator {
    private val json = Json { ignoreUnknownKeys = true }
    private val httpClient: HttpClient = HttpClient.newBuilder()
        .connectTimeout(Duration.ofSeconds(8))
        .build()

    fun estimate(req: AiTradeEstimateRequest, settings: GlobalServerSettings): AiTradeEstimateResponse {
        val envGemini = System.getenv("GEMINI_API_KEY")?.trim().orEmpty()
        val envOpenAi = System.getenv("OPENAI_API_KEY")?.trim().orEmpty()
        val configuredKey = settings.aiApiKey.trim().ifEmpty { envGemini.ifEmpty { envOpenAi } }
        val currency = req.currencyCode.uppercase()
        if (configuredKey.isNotEmpty()) {
            val useOpenAi = settings.aiProvider.equals("OPENAI", ignoreCase = true) || configuredKey.startsWith("sk-")
            val live = runCatching {
                if (useOpenAi) {
                    queryOpenAi(configuredKey, settings.aiModel.ifBlank { "gpt-4o-mini" }, req, currency)
                } else {
                    queryGemini(configuredKey, settings.aiModel.ifBlank { "gemini-2.5-flash" }, req, currency)
                }
            }.getOrNull()
            if (live != null) return live
        }
        return heuristicFallback(req, currency, hasKey = configuredKey.isNotEmpty())
    }

    private fun queryGemini(
        apiKey: String,
        model: String,
        req: AiTradeEstimateRequest,
        currency: String,
    ): AiTradeEstimateResponse {
        val primaryModel = if (model.startsWith("gpt-")) "gemini-2.5-flash" else model.trim()
        val candidates = buildList {
            add(primaryModel)
            if (!primaryModel.endsWith("-preview")) add("$primaryModel-preview")
            add("gemini-2.5-flash")
        }.distinct()
        val body = buildJsonObject {
            put(
                "contents",
                buildJsonArray {
                    add(
                        buildJsonObject {
                            put(
                                "parts",
                                buildJsonArray {
                                    add(buildJsonObject { put("text", buildPrompt(req.itemTitle, req.condition, currency)) })
                                },
                            )
                        },
                    )
                },
            )
        }.toString()
        var lastStatus = 0
        for (candidate in candidates) {
            val uri = URI.create(
                "https://generativelanguage.googleapis.com/v1beta/models/$candidate:generateContent?key=$apiKey",
            )
            val httpReq = HttpRequest.newBuilder(uri)
                .timeout(Duration.ofSeconds(12))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build()
            val resp = httpClient.send(httpReq, HttpResponse.BodyHandlers.ofString())
            lastStatus = resp.statusCode()
            if (lastStatus in 200..299) {
                val text = json.parseToJsonElement(resp.body()).jsonObject["candidates"]
                    ?.jsonArray?.firstOrNull()?.jsonObject
                    ?.get("content")?.jsonObject?.get("parts")?.jsonArray?.firstOrNull()?.jsonObject
                    ?.get("text")?.jsonPrimitive?.content.orEmpty()
                return parseModelJson(req.itemTitle.trim(), currency, text, candidate)
            }
            if (lastStatus != 404) break
        }
        error("Gemini HTTP $lastStatus")
    }

    private fun queryOpenAi(
        apiKey: String,
        model: String,
        req: AiTradeEstimateRequest,
        currency: String,
    ): AiTradeEstimateResponse {
        val cleanModel = if (model.startsWith("gemini")) "gpt-4o-mini" else model
        val body = buildJsonObject {
            put("model", cleanModel)
            put("temperature", 0.2)
            put(
                "messages",
                buildJsonArray {
                    add(
                        buildJsonObject {
                            put("role", "user")
                            put("content", buildPrompt(req.itemTitle, req.condition, currency))
                        },
                    )
                },
            )
        }.toString()
        val httpReq = HttpRequest.newBuilder(URI.create("https://api.openai.com/v1/chat/completions"))
            .timeout(Duration.ofSeconds(12))
            .header("Content-Type", "application/json")
            .header("Authorization", "Bearer $apiKey")
            .POST(HttpRequest.BodyPublishers.ofString(body))
            .build()
        val resp = httpClient.send(httpReq, HttpResponse.BodyHandlers.ofString())
        require(resp.statusCode() in 200..299) { "OpenAI HTTP ${resp.statusCode()}" }
        val text = json.parseToJsonElement(resp.body()).jsonObject["choices"]
            ?.jsonArray?.firstOrNull()?.jsonObject
            ?.get("message")?.jsonObject?.get("content")?.jsonPrimitive?.content.orEmpty()
        return parseModelJson(req.itemTitle.trim(), currency, text, cleanModel)
    }

    private fun buildPrompt(title: String, condition: String, currency: String): String =
        "Estimate realistic secondhand resale market prices in $currency for \"$title\" in $condition condition. " +
            "Reply ONLY with compact JSON: {\"low\":110.0,\"mid\":140.0,\"high\":175.0,\"note\":\"brief 1-sentence rationale\"}"

    private fun parseModelJson(title: String, currency: String, raw: String, modelLabel: String): AiTradeEstimateResponse {
        val block = Regex("\\{[^{}]*\\}").find(raw)?.value ?: error("No JSON in AI output")
        val obj = json.parseToJsonElement(block).jsonObject
        val low = ((obj["low"]?.jsonPrimitive?.content?.toDoubleOrNull() ?: 0.0) * 100.0).toLong().coerceAtLeast(100L)
        val mid = ((obj["mid"]?.jsonPrimitive?.content?.toDoubleOrNull() ?: 0.0) * 100.0).toLong().coerceAtLeast(low)
        val high = ((obj["high"]?.jsonPrimitive?.content?.toDoubleOrNull() ?: 0.0) * 100.0).toLong().coerceAtLeast(mid)
        val note = obj["note"]?.jsonPrimitive?.content ?: "Live secondhand market valuation."
        return AiTradeEstimateResponse(
            itemTitle = title,
            estimatedLowMinor = low,
            estimatedMidMinor = mid,
            estimatedHighMinor = high,
            currencyCode = currency,
            confidenceNote = "AI ($modelLabel): $note",
        )
    }

    private fun heuristicFallback(req: AiTradeEstimateRequest, currency: String, hasKey: Boolean): AiTradeEstimateResponse {
        val base = req.baselineMinor.coerceAtLeast(1000L)
        val factor = when (req.condition.uppercase()) {
            "NEW", "MINT" -> 115L
            "FAIR", "WORN" -> 78L
            else -> 100L
        }
        val mid = (base * factor) / 100L
        val suffix = if (hasKey) {
            "Fallback variance estimate (upstream AI provider unreachable)."
        } else {
            "Condition-adjusted estimate (configure your Gemini or OpenAI API key in Admin Global Settings for live AI lookup)."
        }
        return AiTradeEstimateResponse(
            itemTitle = req.itemTitle.trim(),
            estimatedLowMinor = (mid * 85L) / 100L,
            estimatedMidMinor = mid,
            estimatedHighMinor = (mid * 115L) / 100L,
            currencyCode = currency,
            confidenceNote = suffix,
        )
    }
}
