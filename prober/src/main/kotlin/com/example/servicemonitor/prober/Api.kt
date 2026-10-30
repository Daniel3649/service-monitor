package com.example.servicemonitor.prober

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.node.NullNode
import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.net.http.HttpTimeoutException
import java.time.Instant
import java.util.concurrent.ExecutionException
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

val json = jacksonObjectMapper().enable(com.fasterxml.jackson.databind.DeserializationFeature.FAIL_ON_TRAILING_TOKENS)

class ProbeError(message: String, val outcome: Outcome = Outcome.ERROR, val retryable: Boolean = false) :
    RuntimeException(message)

fun requireContract(condition: Boolean, message: String) {
    if (!condition) throw ProbeError(message)
}

interface Api {
    fun request(method: String, path: String, body: JsonNode? = null, expectedStatus: Int = 200,
                deadline: Deadline? = null): JsonNode
}

class HttpApi(private val config: Config) : Api, AutoCloseable {
    private val client = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER).build()

    override fun request(method: String, path: String, body: JsonNode?, expectedStatus: Int, deadline: Deadline?): JsonNode {
        val budget = minOf(TimeUnit.MILLISECONDS.toNanos(config.requestTimeoutMs), deadline?.remainingNanos() ?: Long.MAX_VALUE)
        val request = HttpRequest.newBuilder(URI("${config.apiBaseUrl}$path"))
            .header("Accept", "application/json")
            .method(method, body?.let { HttpRequest.BodyPublishers.ofString(json.writeValueAsString(it)) }
                ?: HttpRequest.BodyPublishers.noBody())
        if (body != null) request.header("Content-Type", "application/json")
        val pending = client.sendAsync(request.build(), HttpResponse.BodyHandlers.ofString())
        val response = try {
            // Covers the entire body, including a server that sends headers and then stalls.
            pending.get(budget, TimeUnit.NANOSECONDS)
        } catch (error: InterruptedException) {
            pending.cancel(true)
            Thread.currentThread().interrupt()
            throw error
        } catch (error: TimeoutException) {
            pending.cancel(true)
            throw ProbeError("$method $path timed out", Outcome.TIMEOUT, true)
        } catch (error: ExecutionException) {
            throw ProbeError("$method $path failed: ${error.cause?.message}",
                if (error.cause is HttpTimeoutException) Outcome.TIMEOUT else Outcome.ERROR, true)
        }
        if (response.statusCode() != expectedStatus) {
            throw ProbeError("$method $path returned HTTP ${response.statusCode()}, expected $expectedStatus", retryable = true)
        }
        if (expectedStatus == 204) return NullNode.instance
        requireContract(response.headers().firstValue("content-type").orElse("").contains("application/json"),
            "$method $path did not return JSON")
        return try {
            json.readTree(response.body()) ?: throw ProbeError("Empty JSON response")
        } catch (error: com.fasterxml.jackson.core.JsonProcessingException) {
            throw ProbeError("$method $path returned invalid JSON")
        }
    }

    override fun close() = client.shutdownNow()
}

private val statuses = setOf("UNKNOWN", "UP", "DOWN", "DEGRADED")
fun validId(node: JsonNode?): Boolean = node != null && node.isIntegralNumber && node.canConvertToLong() && node.asLong() > 0
fun validStatus(node: JsonNode): Boolean = node.path("status").asText() in statuses

fun validateServices(value: JsonNode): JsonNode {
    requireContract(value.isArray && value.all { validId(it["id"]) && it.path("name").isTextual &&
        it.path("url").isTextual && validStatus(it) }, "Invalid services list")
    return value
}

fun validateIncidents(value: JsonNode): JsonNode {
    fun timestamp(node: JsonNode?): Instant? = if (node?.isTextual == true) {
        try { Instant.parse(node.asText()) } catch (_: java.time.format.DateTimeParseException) { null }
    } else null
    requireContract(value.isArray && value.all {
        val start = timestamp(it["startedAt"])
        val end = timestamp(it["resolvedAt"])
        validId(it["id"]) && validId(it["serviceId"]) && start != null &&
            (it["resolvedAt"]?.isNull == true || (end != null && end >= start))
    }, "Invalid incidents list")
    return value
}
