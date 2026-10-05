package com.example.servicemonitor.util

import java.net.URI

object MonitoredServiceValidation {
    fun isHttpUrlValid(url: String): Boolean {
        return url.isBlank() || runCatching {
            val uri = URI(url.trim())
            (uri.scheme.equals("http", ignoreCase = true) ||
                uri.scheme.equals("https", ignoreCase = true)) &&
                !uri.host.isNullOrBlank() &&
                (uri.port == -1 || uri.port in 1..65535)
        }.getOrDefault(false)
    }

    fun isResponseTimeWithinTimeout(maxResponseTimeMs: Int, timeoutMs: Int): Boolean {
        return timeoutMs <= 0 || maxResponseTimeMs <= 0 || maxResponseTimeMs < timeoutMs
    }
}
