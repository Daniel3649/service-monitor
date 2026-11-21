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
import org.junit.jupiter.params.provider.CsvSource
import org.junit.jupiter.params.provider.ValueSource
import org.slf4j.LoggerFactory
import org.springframework.mock.web.MockHttpServletRequest
import org.springframework.mock.web.MockHttpServletResponse
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class ApiRequestLoggingFilterTests {
    private val mdcFilter = RequestMdcFilter()
    private val filter = ApiRequestLoggingFilter("test-build", "api-test-pod")
    private val logger = LoggerFactory.getLogger(ApiRequestLoggingFilter::class.java) as Logger
    private val appender = object : ListAppender<ILoggingEvent>() {
        override fun append(event: ILoggingEvent) {
            event.prepareForDeferredProcessing()
            super.append(event)
        }
    }
    private var previousLevel: Level? = null

    @BeforeEach
    fun captureRequestLogs() {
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
    @CsvSource("200,INFO", "204,INFO", "400,WARN", "404,WARN", "500,ERROR", "503,ERROR")
    fun `API responses include identity and one correlated completion event`(status: Int, level: String) {
        val request = MockHttpServletRequest("GET", "/api/services").apply {
            queryString = "secret=not-logged"
            addHeader("X-Request-Id", "demo-shadow-123")
        }
        val response = execute(request, FilterChain { _, outgoing ->
            (outgoing as HttpServletResponse).status = status
        })

        assertEquals("test-build", response.getHeader("X-App-Version"))
        assertEquals("api-test-pod", response.getHeader("X-Pod-Name"))
        assertEquals(status, response.status)
        val event = appender.list.single()
        assertEquals(Level.toLevel(level), event.level)
        assertEquals("GET", event.mdcPropertyMap["http.method"])
        assertEquals("/api/services", event.mdcPropertyMap["url.path"])
        assertEquals(response.getHeader("X-Request-Id"), event.mdcPropertyMap["request_id"])
        val traceId = assertNotNull(response.getHeader("X-Trace-Id"))
        assertEquals(traceId, event.mdcPropertyMap["trace_id"])
        val fields = event.keyValuePairs.associate { it.key to it.value }
        assertEquals("http_request_completed", fields["event"])
        assertEquals(status, fields["http.status_code"])
        assertTrue((fields["duration_ms"] as Double) >= 0)
        assertTrue(!event.formattedMessage.contains("not-logged"))
        assertTrue(!event.mdcPropertyMap.toString().contains("not-logged"))
    }

    @Test
    fun `unhandled failure is logged as 500 and propagates unchanged`() {
        val failure = ServletException("Request failed")

        val thrown = assertFailsWith<ServletException> {
            execute(MockHttpServletRequest("GET", "/api/services"), FilterChain { _, _ -> throw failure })
        }

        assertSame(failure, thrown)
        val event = appender.list.single()
        assertEquals(Level.ERROR, event.level)
        assertEquals(500, event.keyValuePairs.single { it.key == "http.status_code" }.value)
    }

    @ParameterizedTest
    @ValueSource(strings = ["/actuator/health/readiness", "/actuator/prometheus", "/apiary", "/"])
    fun `non API requests do not produce API completion logs`(path: String) {
        val response = execute(MockHttpServletRequest("GET", path), FilterChain { _, _ -> })

        assertNull(response.getHeader("X-App-Version"))
        assertNull(response.getHeader("X-Pod-Name"))
        assertTrue(appender.list.isEmpty())
    }

    @Test
    fun `API identity works with a servlet context path`() {
        val request = MockHttpServletRequest("GET", "/service-monitor/api/services").apply {
            contextPath = "/service-monitor"
        }

        val response = execute(request, FilterChain { _, _ -> })

        assertEquals("test-build", response.getHeader("X-App-Version"))
        assertEquals("api-test-pod", response.getHeader("X-Pod-Name"))
        assertEquals(1, appender.list.size)
    }

    private fun execute(request: MockHttpServletRequest, chain: FilterChain): MockHttpServletResponse {
        val response = MockHttpServletResponse()
        mdcFilter.doFilter(request, response, FilterChain { incoming, outgoing ->
            filter.doFilter(incoming, outgoing, chain)
        })
        return response
    }
}
