package com.example.servicemonitor.service

import com.example.servicemonitor.dto.response.HttpCheckResult
import com.example.servicemonitor.entity.CheckResultStatus
import com.example.servicemonitor.entity.MonitoredServiceEntity
import com.example.servicemonitor.metrics.ServiceMonitorMetrics
import org.springframework.stereotype.Service
import java.io.IOException
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.net.http.HttpTimeoutException
import java.time.Duration
import java.time.Instant
import java.util.concurrent.TimeUnit

@Service
class HttpCheckService(
    private val httpClient: HttpClient,
    private val metrics: ServiceMonitorMetrics
) {
    fun check(service: MonitoredServiceEntity): HttpCheckResult {
        val checkedAt = Instant.now()
        val startedAt = System.nanoTime()

        val checkResult = try {
            val request = HttpRequest.newBuilder(URI.create(service.url))
                .timeout(Duration.ofMillis(service.timeoutMs.toLong()))
                .GET()
                .build()

            val response = httpClient.send(request, HttpResponse.BodyHandlers.ofInputStream())

            response.body().use {
                val responseTimeMs = elapsedMillis(startedAt)
                val httpStatusCode = response.statusCode().toShort()
                val result = when {
                    httpStatusCode != service.expectedStatusCode -> CheckResultStatus.FAILURE
                    responseTimeMs > service.maxResponseTimeMs -> CheckResultStatus.DEGRADED
                    else -> CheckResultStatus.SUCCESS
                }
                val errorMessage = when (result) {
                    CheckResultStatus.FAILURE ->
                        "Expected HTTP ${service.expectedStatusCode}, received $httpStatusCode"
                    CheckResultStatus.DEGRADED ->
                        "Response time $responseTimeMs ms exceeded ${service.maxResponseTimeMs} ms"
                    CheckResultStatus.SUCCESS -> null
                }

                HttpCheckResult(checkedAt, httpStatusCode, responseTimeMs, result, errorMessage)
            }
        } catch (exception: InterruptedException) {
            Thread.currentThread().interrupt()
            throw exception
        } catch (exception: HttpTimeoutException) {
            failure(checkedAt, startedAt, "Request timed out after ${service.timeoutMs} ms")
        } catch (exception: IOException) {
            failure(checkedAt, startedAt, exception.message ?: exception.javaClass.simpleName)
        } catch (exception: IllegalArgumentException) {
            failure(checkedAt, startedAt, exception.message ?: "Invalid HTTP request")
        }
        metrics.recordCheck(checkResult)
        return checkResult
    }

    private fun failure(checkedAt: Instant, startedAt: Long, message: String) = HttpCheckResult(
        checkedAt = checkedAt,
        httpStatusCode = null,
        responseTimeMs = elapsedMillis(startedAt),
        result = CheckResultStatus.FAILURE,
        errorMessage = message
    )

    private fun elapsedMillis(startedAt: Long): Int =
        TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAt)
            .coerceAtMost(Int.MAX_VALUE.toLong())
            .toInt()
}
