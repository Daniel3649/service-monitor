package com.example.servicemonitor.config

import jakarta.servlet.FilterChain
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.slf4j.LoggerFactory
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication
import org.springframework.stereotype.Component
import org.springframework.web.filter.OncePerRequestFilter


@Component
@ConditionalOnWebApplication(
    type = ConditionalOnWebApplication.Type.SERVLET
)
class ProbeFailureLoggingFilter : OncePerRequestFilter() {

    override fun shouldNotFilter(request: HttpServletRequest): Boolean =
        request.requestURI != request.contextPath + READINESS_PATH

    override fun doFilterInternal(
        request: HttpServletRequest,
        response: HttpServletResponse,
        filterChain: FilterChain
    ) {
        try {
            filterChain.doFilter(request, response)
        } catch (exception: Exception) {
            probeLogger.atError()
                .setCause(exception)
                .log("Readiness probe failed")
            throw exception
        }

        if (response.status !in 200..399) {
            probeLogger.atWarn()
                .addKeyValue("http.status_code", response.status)
                .log("Readiness probe returned unsuccessful status")
        }
    }

    companion object {
        private const val READINESS_PATH = "/actuator/health/readiness"

        private val probeLogger = LoggerFactory.getLogger(
            ProbeFailureLoggingFilter::class.java
        )
    }
}
