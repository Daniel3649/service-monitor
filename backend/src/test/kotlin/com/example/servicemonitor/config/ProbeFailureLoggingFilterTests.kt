package com.example.servicemonitor.config

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import jakarta.servlet.FilterChain
import jakarta.servlet.ServletException
import jakarta.servlet.http.HttpServletResponse
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.MethodSource
import org.junit.jupiter.params.provider.ValueSource
import org.slf4j.LoggerFactory
import org.springframework.mock.web.MockHttpServletRequest
import org.springframework.mock.web.MockHttpServletResponse
import java.io.IOException
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class ProbeFailureLoggingFilterTests {
    private val mdcFilter = RequestMdcFilter()
    private val filter = ProbeFailureLoggingFilter()
    private val logger = LoggerFactory.getLogger(ProbeFailureLoggingFilter::class.java) as Logger
    private val appender = object : ListAppender<ILoggingEvent>() {
        override fun append(event: ILoggingEvent) {
            event.prepareForDeferredProcessing()
            super.append(event)
        }
    }
    private var previousLevel: Level? = null

    @BeforeEach
    fun captureProbeLogs() {
        previousLevel = logger.level
        logger.level = Level.INFO
        appender.context = logger.loggerContext
        appender.start()
        logger.addAppender(appender)
    }

    @AfterEach
    fun restoreLogger() {
        logger.detachAppender(appender)
        appender.stop()
        logger.level = previousLevel
    }

    @ParameterizedTest
    @ValueSource(ints = [200, 204, 302, 399])
    fun `successful probe responses are not logged`(status: Int) {
        executeRequest("/actuator/health/readiness", status)

        assertTrue(appender.list.isEmpty())
    }

    @ParameterizedTest
    @ValueSource(ints = [400, 404, 499, 500, 502, 503, 599])
    fun `unsuccessful probe responses are logged once with request details`(status: Int) {
        executeRequest("/actuator/health/readiness", status)

        val event = appender.list.single()
        assertEquals(Level.WARN, event.level)
        assertEquals("Readiness probe returned unsuccessful status", event.formattedMessage)
        assertEquals("GET", event.mdcPropertyMap["http.method"])
        assertEquals("/actuator/health/readiness", event.mdcPropertyMap["url.path"])
        assertEquals(status, event.keyValuePairs.single { it.key == "http.status_code" }.value)
    }

    @ParameterizedTest
    @ValueSource(strings = ["/api/services", "/api/incidents", "/actuator/health", "/actuator/health/readiness/other"])
    fun `server errors outside the probe endpoint are not logged`(path: String) {
        executeRequest(path, 500)

        assertTrue(appender.list.isEmpty())
    }

    @ParameterizedTest
    @MethodSource("probeFailures")
    fun `probe exceptions are logged with stack trace and rethrown unchanged`(failure: Exception) {
        val request = MockHttpServletRequest("GET", "/actuator/health/readiness").apply {
            addHeader("traceparent", "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01")
        }
        val response = MockHttpServletResponse()

        val thrown = assertFailsWith<Exception> {
            executeFilter(request, response, FilterChain { _, _ -> throw failure })
        }

        assertSame(failure, thrown)
        val event = appender.list.single()
        assertEquals(Level.ERROR, event.level)
        assertEquals("Readiness probe failed", event.formattedMessage)
        assertEquals("GET", event.mdcPropertyMap["http.method"])
        assertEquals("/actuator/health/readiness", event.mdcPropertyMap["url.path"])
        val traceId = assertNotNull(event.mdcPropertyMap["trace_id"])
        assertEquals(traceId, response.getHeader("X-Trace-Id"))
        val throwable = assertNotNull(event.throwableProxy)
        assertEquals(failure.javaClass.name, throwable.className)
        assertEquals(failure.message, throwable.message)
        assertTrue(throwable.stackTraceElementProxyArray.isNotEmpty())
    }

    @Test
    fun `direct probe exceptions are logged with a generated trace ID`() {
        val request = MockHttpServletRequest("GET", "/actuator/health/readiness")
        val response = MockHttpServletResponse()

        assertFailsWith<ServletException> {
            executeFilter(request, response, FilterChain { _, _ -> throw ServletException("Probe failed") })
        }

        val event = appender.list.single()
        assertEquals(Level.ERROR, event.level)
        assertNotNull(event.throwableProxy)
        val traceId = assertNotNull(event.mdcPropertyMap["trace_id"])
        assertTrue(traceId.matches(Regex("[0-9a-f]{32}")))
        assertEquals(traceId, response.getHeader("X-Trace-Id"))
    }

    @Test
    fun `API exceptions propagate without probe messages`() {
        val failure = ServletException("API failed")
        val request = MockHttpServletRequest("GET", "/api/services")
        val response = MockHttpServletResponse()

        val thrown = assertFailsWith<ServletException> {
            executeFilter(request, response, FilterChain { _, _ -> throw failure })
        }

        assertSame(failure, thrown)
        assertTrue(appender.list.isEmpty())
    }

    private fun executeRequest(path: String, status: Int) {
        val request = MockHttpServletRequest("GET", path)
        val response = MockHttpServletResponse()
        var handlerCalls = 0

        executeFilter(request, response, FilterChain { incomingRequest, outgoingResponse ->
            handlerCalls++
            assertSame(request, incomingRequest)
            assertSame(response, outgoingResponse)
            (outgoingResponse as HttpServletResponse).status = status
        })

        assertEquals(1, handlerCalls)
        assertEquals(status, response.status)
    }

    private fun executeFilter(
        request: MockHttpServletRequest,
        response: MockHttpServletResponse,
        filterChain: FilterChain
    ) {
        mdcFilter.doFilter(request, response, FilterChain { incomingRequest, outgoingResponse ->
            filter.doFilter(incomingRequest, outgoingResponse, filterChain)
        })
    }

    companion object {
        @JvmStatic
        fun probeFailures(): List<Exception> = listOf(
            ServletException("Probe handler failed"),
            IOException("Probe connection failed"),
            IllegalStateException("Probe state failed")
        )
    }
}
