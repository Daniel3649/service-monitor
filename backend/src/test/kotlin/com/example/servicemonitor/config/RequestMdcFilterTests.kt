package com.example.servicemonitor.config

import jakarta.servlet.FilterChain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import org.slf4j.MDC
import org.springframework.mock.web.MockHttpServletRequest
import org.springframework.mock.web.MockHttpServletResponse
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNotEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue

class RequestMdcFilterTests {
    private val filter = RequestMdcFilter()
    private var previousContext: Map<String, String>? = null

    @BeforeEach
    fun saveContext() {
        previousContext = MDC.getCopyOfContextMap()
        MDC.clear()
    }

    @AfterEach
    fun restoreContext() {
        previousContext?.let { MDC.setContextMap(it) } ?: MDC.clear()
    }

    @ParameterizedTest
    @ValueSource(strings = ["/api/services", "/actuator/health/readiness"])
    fun `request context is available downstream and removed after processing`(path: String) {
        val request = MockHttpServletRequest("GET", path).apply {
            queryString = "status=DOWN"
            addHeader("traceparent", TRACEPARENT)
        }
        val response = MockHttpServletResponse()
        var handlerCalls = 0

        filter.doFilter(request, response, FilterChain { _, _ ->
            handlerCalls++
            assertEquals("GET", MDC.get("http.method"))
            assertEquals(path, MDC.get("url.path"))
            val traceId = assertNotNull(MDC.get("trace_id"))
            assertTrue(traceId.matches(Regex("[0-9a-f]{32}")))
            assertEquals(traceId, response.getHeader("X-Trace-Id"))
        })

        assertEquals(1, handlerCalls)
        assertTrue(MDC.getCopyOfContextMap().isNullOrEmpty())
    }

    @ParameterizedTest
    @ValueSource(booleans = [false, true])
    fun `previous context is restored after success and failure`(fail: Boolean) {
        val context = mapOf(
            "http.method" to "GET",
            "url.path" to "/previous-request",
            "trace_id" to "existing-trace",
            "request_id" to "previous-request-id"
        )
        MDC.setContextMap(context)
        val request = MockHttpServletRequest("POST", "/api/services").apply {
            addHeader("traceparent", TRACEPARENT)
        }
        val response = MockHttpServletResponse()
        val failure = IllegalStateException("Request failed")
        val chain = FilterChain { _, _ ->
            assertEquals("POST", MDC.get("http.method"))
            assertEquals("/api/services", MDC.get("url.path"))
            val traceId = assertNotNull(MDC.get("trace_id"))
            assertEquals(INCOMING_TRACE_ID, traceId)
            assertEquals(traceId, response.getHeader("X-Trace-Id"))
            MDC.put("temporary", "request-value")
            if (fail) throw failure
        }

        if (fail) {
            val thrown = assertFailsWith<IllegalStateException> {
                filter.doFilter(request, response, chain)
            }
            assertSame(failure, thrown)
        } else {
            filter.doFilter(request, response, chain)
        }

        assertEquals(context, MDC.getCopyOfContextMap())
    }

    @ParameterizedTest
    @ValueSource(strings = ["demo-shadow-123", "4bf92f35-77b3-4da6-a3ce-929d0e0e4736", "audience:beta.request_1"])
    fun `incoming request ID is preserved while a trace ID is generated`(requestId: String) {
        val request = MockHttpServletRequest("GET", "/api/services").apply {
            addHeader("X-Request-Id", requestId)
        }
        val response = MockHttpServletResponse()

        filter.doFilter(request, response, FilterChain { _, _ ->
            assertEquals(requestId, MDC.get("request_id"))
            assertEquals(requestId, response.getHeader("X-Request-Id"))
            val traceId = assertNotNull(MDC.get("trace_id"))
            assertEquals(traceId, response.getHeader("X-Trace-Id"))
        })

        assertTrue(MDC.getCopyOfContextMap().isNullOrEmpty())
    }

    @ParameterizedTest
    @ValueSource(strings = ["", " ", "id with spaces", "id,another-id", "id\r\nInjected: value"])
    fun `invalid request ID is replaced with a generated ID`(requestId: String) {
        assertGeneratedRequestId(MockHttpServletRequest("GET", "/api/services").apply {
            addHeader("X-Request-Id", requestId)
        })
    }

    @Test
    fun `missing oversized and repeated request IDs receive distinct generated IDs`() {
        val requests = listOf(
            MockHttpServletRequest("GET", "/api/services"),
            MockHttpServletRequest("GET", "/api/services").apply {
                addHeader("X-Request-Id", "a".repeat(129))
            },
            MockHttpServletRequest("GET", "/api/services").apply {
                addHeader("X-Request-Id", "first")
                addHeader("X-Request-Id", "second")
            }
        )

        assertEquals(requests.size, requests.map(::assertGeneratedRequestId).toSet().size)
    }

    @ParameterizedTest
    @ValueSource(strings = [
        "00-$INCOMING_TRACE_ID-$PARENT_ID-00",
        "00-$INCOMING_TRACE_ID-$PARENT_ID-01",
        "01-$INCOMING_TRACE_ID-$PARENT_ID-01-extra-fields",
        "fe-$INCOMING_TRACE_ID-$PARENT_ID-ff"
    ])
    fun `trace ID is copied from valid traceparent`(traceparent: String) {
        val request = MockHttpServletRequest("GET", "/api/services").apply {
            addHeader("TraceParent", traceparent)
            addHeader("X-Trace-Id", FALLBACK_TRACE_ID)
        }

        assertEquals(INCOMING_TRACE_ID, traceIdFor(request))
    }

    @ParameterizedTest
    @ValueSource(strings = [
        "invalid",
        "00-$INCOMING_TRACE_ID-$PARENT_ID-0",
        "ff-$INCOMING_TRACE_ID-$PARENT_ID-01",
        "00-00000000000000000000000000000000-$PARENT_ID-01",
        "00-$INCOMING_TRACE_ID-0000000000000000-01",
        "00-$INCOMING_TRACE_ID-$PARENT_ID-zz",
        "00-4BF92F3577B34DA6A3CE929D0E0E4736-$PARENT_ID-01",
        "00-$INCOMING_TRACE_ID-$PARENT_ID-01-extra",
        "$TRACEPARENT,$TRACEPARENT",
        "00$INCOMING_TRACE_ID-$PARENT_ID-01"
    ])
    fun `invalid traceparent is replaced with a generated trace ID`(traceparent: String) {
        val request = MockHttpServletRequest("GET", "/api/services").apply {
            addHeader("traceparent", traceparent)
            addHeader("X-Trace-Id", FALLBACK_TRACE_ID)
        }

        assertGeneratedTraceId(request)
    }

    @ParameterizedTest
    @ValueSource(strings = [
        INCOMING_TRACE_ID, " \t4BF92F3577B34DA6A3CE929D0E0E4736\t ",
        "", " ", "invalid", "00000000000000000000000000000000",
        "4bf92f3577b34da6a3ce929d0e0e473", "4bf92f35-77b3-4da6-a3ce-929d0e0e4736"
    ])
    fun `custom trace ID header is ignored and a fresh trace ID is generated`(traceId: String) {
        val request = MockHttpServletRequest("GET", "/api/services").apply {
            addHeader("X-Trace-Id", traceId)
        }

        assertNotEquals(traceId, assertGeneratedTraceId(request))
    }

    @ParameterizedTest
    @ValueSource(strings = ["traceparent", "X-Trace-Id"])
    fun `multiple trace header values are ignored and a trace ID is generated`(header: String) {
        val value = if (header == "traceparent") TRACEPARENT else INCOMING_TRACE_ID
        val request = MockHttpServletRequest("GET", "/api/services").apply {
            addHeader(header, value)
            addHeader(header, value)
        }

        assertGeneratedTraceId(request)
    }

    @Test
    fun `request without tracing context does not inherit the previous request trace ID`() {
        val tracedRequest = MockHttpServletRequest("GET", "/api/services").apply {
            addHeader("traceparent", TRACEPARENT)
        }

        assertEquals(INCOMING_TRACE_ID, traceIdFor(tracedRequest))
        val first = assertGeneratedTraceId(MockHttpServletRequest("GET", "/api/services"))
        val second = assertGeneratedTraceId(MockHttpServletRequest("GET", "/api/services"))
        assertNotEquals(first, second)
    }

    @Test
    fun `request without traceparent replaces stale trace ID while preserving outer context`() {
        val context = mapOf("trace_id" to INCOMING_TRACE_ID, "other_field" to "existing-value")
        MDC.setContextMap(context)
        val response = MockHttpServletResponse()

        filter.doFilter(MockHttpServletRequest("GET", "/api/services"), response, FilterChain { _, _ ->
            val traceId = assertNotNull(MDC.get("trace_id"))
            assertNotEquals(INCOMING_TRACE_ID, traceId)
            assertEquals(traceId, response.getHeader("X-Trace-Id"))
            assertEquals("existing-value", MDC.get("other_field"))
        })

        assertNotNull(response.getHeader("X-Trace-Id"))
        assertEquals(context, MDC.getCopyOfContextMap())
    }

    private fun traceIdFor(request: MockHttpServletRequest): String? {
        val response = MockHttpServletResponse()
        var traceId: String? = null
        filter.doFilter(request, response, FilterChain { _, _ ->
            traceId = MDC.get("trace_id")
        })

        assertEquals(traceId, response.getHeader("X-Trace-Id"))
        assertTrue(MDC.getCopyOfContextMap().isNullOrEmpty())
        return traceId
    }

    private fun assertGeneratedRequestId(request: MockHttpServletRequest): String {
        val response = MockHttpServletResponse()
        filter.doFilter(request, response, FilterChain { _, _ ->
            assertEquals(response.getHeader("X-Request-Id"), MDC.get("request_id"))
        })

        val requestId = assertNotNull(response.getHeader("X-Request-Id"))
        assertEquals(requestId, UUID.fromString(requestId).toString())
        assertTrue(MDC.getCopyOfContextMap().isNullOrEmpty())
        return requestId
    }

    private fun assertGeneratedTraceId(request: MockHttpServletRequest): String {
        val traceId = assertNotNull(traceIdFor(request))
        assertTrue(traceId.matches(Regex("[0-9a-f]{32}")))
        assertTrue(traceId.any { it != '0' })
        assertNotEquals(INCOMING_TRACE_ID, traceId)
        assertNotEquals(FALLBACK_TRACE_ID, traceId)
        return traceId
    }

    companion object {
        private const val INCOMING_TRACE_ID = "4bf92f3577b34da6a3ce929d0e0e4736"
        private const val FALLBACK_TRACE_ID = "0123456789abcdef0123456789abcdef"
        private const val PARENT_ID = "00f067aa0ba902b7"
        private const val TRACEPARENT = "00-$INCOMING_TRACE_ID-$PARENT_ID-01"
    }
}
