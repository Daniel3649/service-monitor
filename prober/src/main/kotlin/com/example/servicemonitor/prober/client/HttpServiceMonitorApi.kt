package com.example.servicemonitor.prober.client

import com.example.servicemonitor.prober.client.model.Incident
import com.example.servicemonitor.prober.client.model.MonitoredService
import com.example.servicemonitor.prober.client.model.ServiceSettings
import com.example.servicemonitor.prober.config.ProberConfig
import com.example.servicemonitor.prober.measurement.Deadline
import com.example.servicemonitor.prober.measurement.ProbeFailure
import com.example.servicemonitor.prober.measurement.ProbeOutcome
import com.fasterxml.jackson.core.JsonProcessingException
import com.fasterxml.jackson.databind.DeserializationFeature
import com.fasterxml.jackson.databind.MapperFeature
import com.fasterxml.jackson.databind.json.JsonMapper
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule
import com.fasterxml.jackson.module.kotlin.kotlinModule
import com.fasterxml.jackson.module.kotlin.readValue
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.net.http.HttpTimeoutException
import java.util.concurrent.ExecutionException
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

class HttpServiceMonitorApi(private val config: ProberConfig) : ServiceMonitorApi, AutoCloseable {
    private val httpClient = HttpClient.newBuilder()
        .followRedirects(HttpClient.Redirect.NEVER)
        .build()

    private val objectMapper = JsonMapper.builder()
        .addModule(kotlinModule())
        .addModule(JavaTimeModule())
        .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
        .disable(DeserializationFeature.ACCEPT_FLOAT_AS_INT)
        .disable(MapperFeature.ALLOW_COERCION_OF_SCALARS)
        .enable(DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES)
        .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
        .build()

    override fun listServices(): List<MonitoredService> = requestList("/api/services")

    override fun getService(serviceId: Long, deadline: Deadline): MonitoredService =
        requestJson("GET", "/api/services/$serviceId", deadline = deadline)

    override fun createService(settings: ServiceSettings, deadline: Deadline): MonitoredService =
        requestJson("POST", "/api/services", settings, expectedStatus = 201, deadline = deadline)

    override fun updateService(serviceId: Long, settings: ServiceSettings, deadline: Deadline): MonitoredService =
        requestJson("PUT", "/api/services/$serviceId", settings, deadline = deadline)

    override fun deleteService(serviceId: Long, deadline: Deadline?) {
        exchange("DELETE", "/api/services/$serviceId", expectedStatus = 204, deadline = deadline)
    }

    override fun verifyServiceDeleted(serviceId: Long, deadline: Deadline) {
        val error: ApiError = requestJson("GET", "/api/services/$serviceId", expectedStatus = 404, deadline = deadline)
        if (error.code != "SERVICE_NOT_FOUND") {
            throw ProbeFailure("Deletion was not confirmed by the API")
        }
    }

    override fun listIncidents(serviceId: Long?, deadline: Deadline?): List<Incident> {
        val path = if (serviceId == null) "/api/incidents" else "/api/services/$serviceId/incidents"
        return requestList(path, deadline)
    }

    private inline fun <reified T : Any> requestList(path: String, deadline: Deadline? = null): List<T> {
        val items: List<T?> = requestJson("GET", path, deadline = deadline)
        return items.map { it ?: throw ProbeFailure("GET $path returned a null list item") }
    }

    private inline fun <reified T : Any> requestJson(
        method: String,
        path: String,
        body: Any? = null,
        expectedStatus: Int = 200,
        deadline: Deadline? = null,
    ): T {
        val response = exchange(method, path, body, expectedStatus, deadline)
        val contentType = response.headers().firstValue("content-type").orElse("")
        if (!contentType.contains("application/json")) {
            throw ProbeFailure("$method $path did not return JSON")
        }

        return try {
            val decoded: T? = objectMapper.readValue(response.body())
            decoded ?: throw ProbeFailure("$method $path returned null")
        } catch (error: JsonProcessingException) {
            throw ProbeFailure("$method $path returned invalid data: ${error.originalMessage}")
        }
    }

    private fun exchange(
        method: String,
        path: String,
        body: Any? = null,
        expectedStatus: Int,
        deadline: Deadline?,
    ): HttpResponse<String> {
        val timeoutNanos = minOf(
            TimeUnit.MILLISECONDS.toNanos(config.requestTimeoutMs),
            deadline?.remainingNanos() ?: Long.MAX_VALUE,
        )
        val requestBody = if (body == null) {
            HttpRequest.BodyPublishers.noBody()
        } else {
            HttpRequest.BodyPublishers.ofString(objectMapper.writeValueAsString(body))
        }
        val request = HttpRequest.newBuilder(URI("${config.apiBaseUrl}$path"))
            .header("Accept", "application/json")
            .method(method, requestBody)

        if (body != null) request.header("Content-Type", "application/json")

        val pendingResponse = httpClient.sendAsync(request.build(), HttpResponse.BodyHandlers.ofString())
        val response = try {
            pendingResponse.get(timeoutNanos, TimeUnit.NANOSECONDS)
        } catch (error: InterruptedException) {
            pendingResponse.cancel(true)
            Thread.currentThread().interrupt()
            throw error
        } catch (error: TimeoutException) {
            pendingResponse.cancel(true)
            throw ProbeFailure("$method $path timed out", ProbeOutcome.TIMEOUT, retryable = true)
        } catch (error: ExecutionException) {
            val outcome = if (error.cause is HttpTimeoutException) ProbeOutcome.TIMEOUT else ProbeOutcome.ERROR
            throw ProbeFailure("$method $path failed: ${error.cause}", outcome, retryable = true)
        }
        if (response.statusCode() != expectedStatus) {
            throw ProbeFailure("$method $path returned HTTP ${response.statusCode()}, expected $expectedStatus", retryable = true)
        }

        return response
    }

    override fun close() = httpClient.shutdownNow()

    private data class ApiError(val code: String)
}
