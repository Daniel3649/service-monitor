package com.example.servicemonitor.dto.request

import com.fasterxml.jackson.annotation.JsonIgnore
import jakarta.validation.constraints.AssertTrue
import jakarta.validation.constraints.Max
import jakarta.validation.constraints.Min
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Positive
import jakarta.validation.constraints.Size
import java.net.URI

data class CreateMonitoredServiceForm(
    @field:NotBlank(message = "{service.name.required}")
    @field:Size(max = 100, message = "{service.name.size}")
    var name: String = "",

    @field:NotBlank(message = "{service.url.required}")
    @field:Size(max = 2048, message = "{service.url.size}")
    var url: String = "",

    @field:Min(100, message = "{service.expectedStatusCode.range}")
    @field:Max(599, message = "{service.expectedStatusCode.range}")
    var expectedStatusCode: Int = 200,

    @field:Min(5, message = "{service.checkIntervalSeconds.min}")
    var checkIntervalSeconds: Int = 30,

    @field:Positive(message = "{service.timeoutMs.positive}")
    var timeoutMs: Int = 5000,

    @field:Positive(message = "{service.maxResponseTimeMs.positive}")
    var maxResponseTimeMs: Int = 1000
) {
    @get:JsonIgnore
    @get:AssertTrue(message = "{service.url.http}")
    val isHttpUrlValid: Boolean
        get() = url.isBlank() || runCatching {
            val uri = URI(url.trim())
            (uri.scheme.equals("http", ignoreCase = true) ||
                uri.scheme.equals("https", ignoreCase = true)) &&
                !uri.host.isNullOrBlank() &&
                (uri.port == -1 || uri.port in 1..65535)
        }.getOrDefault(false)

    @get:JsonIgnore
    @get:AssertTrue(message = "{service.maxResponseTimeMs.lessThanTimeout}")
    val isResponseTimeWithinTimeout: Boolean
        get() = timeoutMs <= 0 || maxResponseTimeMs <= 0 || maxResponseTimeMs < timeoutMs
}
