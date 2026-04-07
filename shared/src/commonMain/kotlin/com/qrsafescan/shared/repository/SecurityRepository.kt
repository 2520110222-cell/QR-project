package com.qrsafescan.shared.repository

import com.qrsafescan.shared.model.AnalysisRequest
import com.qrsafescan.shared.model.AnalysisResponse
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.isSuccess
import io.ktor.http.contentType
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

class SecurityRepository(
    private val client: HttpClient,
    private val baseUrl: String,
) {
    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    suspend fun analyzeUrl(url: String): AnalysisResponse {
        val response = client.post("$baseUrl/analyze") {
            contentType(ContentType.Application.Json)
            setBody(AnalysisRequest(url = url.trim()))
        }

        val rawBody = response.bodyAsText()

        if (!response.status.isSuccess()) {
            throw IllegalStateException("서버 오류(${response.status.value}): $rawBody")
        }

        return try {
            json.decodeFromString<AnalysisResponse>(rawBody)
        } catch (e: SerializationException) {
            throw IllegalStateException("응답 파싱 실패: $rawBody", e)
        }
    }
}
