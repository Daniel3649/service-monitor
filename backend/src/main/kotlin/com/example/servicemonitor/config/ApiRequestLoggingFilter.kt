package com.example.servicemonitor.config

import jakarta.servlet.FilterChain
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Value
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication
import org.springframework.core.Ordered
import org.springframework.core.annotation.Order
import org.springframework.stereotype.Component
import org.springframework.web.filter.OncePerRequestFilter

@Component
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@Order(Ordered.HIGHEST_PRECEDENCE + 1)
class ApiRequestLoggingFilter(
    @Value("\${build.version:unknown}") private val version: String,
    @Value("\${pod.name:unknown}") private val podName: String
) : OncePerRequestFilter() {
    override fun shouldNotFilter(request: HttpServletRequest): Boolean {
        val path = request.requestURI.removePrefix(request.contextPath)
        return path != "/api" && !path.startsWith("/api/")
    }

    override fun doFilterInternal(
        request: HttpServletRequest,
        response: HttpServletResponse,
        filterChain: FilterChain
    ) {
        response.setHeader("X-App-Version", version)
        response.setHeader("X-Pod-Name", podName)
        val startedAt = System.nanoTime()
        var completed = false

        try {
            filterChain.doFilter(request, response)
            completed = true
        } finally {
            val status = if (completed) response.status else HttpServletResponse.SC_INTERNAL_SERVER_ERROR
            val event = when {
                status >= 500 -> requestLogger.atError()
                status >= 400 -> requestLogger.atWarn()
                else -> requestLogger.atInfo()
            }
            event
                .addKeyValue("event", "http_request_completed")
                .addKeyValue("http.status_code", status)
                .addKeyValue("duration_ms", (System.nanoTime() - startedAt) / 1_000_000.0)
                .log("API request completed")
        }
    }

    companion object {
        private val requestLogger = LoggerFactory.getLogger(ApiRequestLoggingFilter::class.java)
    }
}
