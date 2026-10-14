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
    private val probeLogger = LoggerFactory.getLogger(javaClass)

    override fun shouldNotFilter(request: HttpServletRequest) : Boolean =
        request.requestURI != "/actuator/health/readiness"

    override fun doFilterInternal(
        request: HttpServletRequest,
        response: HttpServletResponse,
        filterChain: FilterChain
    ) {
        try {
            filterChain.doFilter(request, response)
        } catch (exception: Exception) {
            probeLogger.error(
                "Probe request failed: method={} path={}",
                request.method,
                request.requestURI,
                exception
            )
            throw exception
        }

        if (response.status in 500..599) {
            probeLogger.warn(
                "Probe returned an error: method={} path={} status={}",
                request.method,
                request.requestURI,
                response.status
            )
        }
    }
}