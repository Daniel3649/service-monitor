package com.example.servicemonitor.config

import jakarta.servlet.FilterChain
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.slf4j.MDC
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication
import org.springframework.core.Ordered
import org.springframework.core.annotation.Order
import org.springframework.stereotype.Component
import org.springframework.web.filter.OncePerRequestFilter

@Component
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@Order(Ordered.HIGHEST_PRECEDENCE)
class RequestMdcFilter : OncePerRequestFilter() {
    override fun doFilterInternal(
        request: HttpServletRequest,
        response: HttpServletResponse,
        filterChain: FilterChain
    ) {
        val previousContext = MDC.getCopyOfContextMap()
        val traceId = extractTraceId(request)

        try {
            if (traceId == null) {
                MDC.remove("trace_id")
            } else {
                MDC.put("trace_id", traceId)
                response.setHeader("X-Trace-Id", traceId)
            }
            MDC.put("http.method", request.method)
            MDC.put("url.path", request.requestURI)
            filterChain.doFilter(request, response)
        } finally {
            if (previousContext == null) {
                MDC.clear()
            } else {
                MDC.setContextMap(previousContext)
            }
        }
    }

    private fun extractTraceId(request: HttpServletRequest): String? =
        request.getHeaders("traceparent").toList().singleOrNull()
            ?.trim(' ', '\t')
            ?.let(::traceIdFromTraceparent)

    private fun traceIdFromTraceparent(value: String): String? {
        val match = TRACEPARENT.matchEntire(value) ?: return null
        val (version, traceId, parentId, extraFields) = match.destructured

        if (version == "ff" || (version == "00" && extraFields.isNotEmpty())) return null
        if (traceId.all { it == '0' } || parentId.all { it == '0' }) return null

        return traceId
    }

    companion object {
        private val TRACEPARENT = Regex("([0-9a-f]{2})-([0-9a-f]{32})-([0-9a-f]{16})-[0-9a-f]{2}(-.*)?")
    }
}
