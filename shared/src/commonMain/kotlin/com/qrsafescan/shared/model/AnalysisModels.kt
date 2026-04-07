package com.qrsafescan.shared.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class AnalysisRequest(
    val url: String,
)

@Serializable
data class AnalysisResponse(
    val url: String,
    val score: Int,
    val result: String,
    val reason: String,
    @SerialName("server_source")
    val serverSource: String? = null,
)
