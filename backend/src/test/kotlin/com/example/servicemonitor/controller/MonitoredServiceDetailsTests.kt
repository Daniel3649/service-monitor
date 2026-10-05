package com.example.servicemonitor.controller

import com.example.servicemonitor.dto.response.CheckResultListItem
import com.example.servicemonitor.dto.response.ServiceDetails
import com.example.servicemonitor.entity.CheckResultEntity
import com.example.servicemonitor.entity.CheckResultStatus
import com.example.servicemonitor.entity.IncidentEntity
import com.example.servicemonitor.entity.MonitoredServiceEntity
import com.example.servicemonitor.entity.ServiceStatus
import com.example.servicemonitor.repository.CheckResultRepository
import com.example.servicemonitor.repository.IncidentRepository
import com.example.servicemonitor.repository.MonitoredServiceRepository
import com.example.servicemonitor.service.CheckResultService
import com.example.servicemonitor.service.IncidentService
import com.example.servicemonitor.service.MonitoredServiceService
import org.hamcrest.Matchers.containsString
import org.hamcrest.Matchers.not
import org.junit.jupiter.api.Test
import org.mockito.Mockito.`when`
import org.mockito.Mockito.mock
import org.mockito.Mockito.verify
import org.mockito.Mockito.verifyNoInteractions
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest
import org.springframework.context.annotation.Import
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.content
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.model
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.view
import java.time.Instant
import java.util.Optional
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

@WebMvcTest(MonitoredServiceController::class, properties = ["spring.thymeleaf.cache=false"])
@Import(MonitoredServiceService::class, CheckResultService::class, IncidentService::class)
class MonitoredServiceDetailsTests {
    @MockitoBean
    private lateinit var repository: MonitoredServiceRepository

    @MockitoBean
    private lateinit var checkResultRepository: CheckResultRepository

    @MockitoBean
    private lateinit var incidentRepository: IncidentRepository

    @Autowired
    private lateinit var mockMvc: MockMvc

    @Autowired
    private lateinit var checkResultService: CheckResultService

    @Test
    fun `new service card shows settings and empty histories`() {
        val service = existingService()
        `when`(repository.findById(7)).thenReturn(Optional.of(service))
        val result = mockMvc.perform(get("/service/7"))
            .andExpect(status().isOk)
            .andExpect(view().name("service/details"))
            .andExpect(content().string(containsString("<h1>API</h1>")))
            .andExpect(content().string(containsString("https://example.com/health")))
            .andExpect(content().string(containsString("<dd>204</dd>")))
            .andExpect(content().string(containsString("<dd>15</dd>")))
            .andExpect(content().string(containsString("<dd>3000</dd>")))
            .andExpect(content().string(containsString("<dd>800</dd>")))
            .andExpect(content().string(containsString("UNKNOWN")))
            .andExpect(content().string(containsString("No checks yet.")))
            .andExpect(content().string(containsString("No incidents yet.")))
            .andExpect(content().string(containsString("href=\"/service/7/edit\"")))
            .andExpect(content().string(containsString("href=\"/service\"")))
            .andReturn()
        val dto = assertIs<ServiceDetails>(result.modelAndView!!.model["service"])
        assertEquals(service.id, dto.id)
        assertEquals(service.lastCheckedAt, dto.lastCheckedAt)
        assertEquals(service.nextCheckAt, dto.nextCheckAt)
        assertEquals(service.createdAt, dto.createdAt)
        assertEquals(service.updatedAt, dto.updatedAt)
        verify(checkResultRepository).findTop50ByServiceIdOrderByCheckedAtDesc(7)
        verify(incidentRepository).findAllByServiceIdOrderByStartedAtDesc(7)
    }

    @Test
    fun `card displays current monitoring state`() {
        val service = existingService().apply {
            status = ServiceStatus.DOWN
            consecutiveFailures = 3
            lastCheckedAt = Instant.parse("2026-01-01T12:00:00Z")
        }
        `when`(repository.findById(7)).thenReturn(Optional.of(service))
        mockMvc.perform(get("/service/7"))
            .andExpect(status().isOk)
            .andExpect(content().string(containsString("<dd>DOWN</dd>")))
            .andExpect(content().string(containsString("<dd>3</dd>")))
            .andExpect(content().string(containsString("2026-01-01T12:00:00Z")))
    }

    @Test
    fun `card displays successful and failed checks with nullable HTTP data`() {
        val service = existingService()
        val newestTime = Instant.parse("2026-01-01T12:01:00Z")
        val olderTime = Instant.parse("2026-01-01T12:00:00Z")
        `when`(repository.findById(7)).thenReturn(Optional.of(service))
        `when`(checkResultRepository.findTop50ByServiceIdOrderByCheckedAtDesc(7)).thenReturn(listOf(
            CheckResultEntity(id = 12, service = service, checkedAt = newestTime,
                result = CheckResultStatus.FAILURE, errorMessage = "Request timed out"),
            CheckResultEntity(id = 11, service = service, checkedAt = olderTime,
                httpStatusCode = 204, responseTimeMs = 350, result = CheckResultStatus.SUCCESS)
        ))
        val result = mockMvc.perform(get("/service/7"))
            .andExpect(status().isOk)
            .andExpect(model().attribute("checks", listOf(
                CheckResultListItem(12, newestTime, null, null, CheckResultStatus.FAILURE, "Request timed out"),
                CheckResultListItem(11, olderTime, 204, 350, CheckResultStatus.SUCCESS, null)
            )))
            .andExpect(content().string(containsString("FAILURE")))
            .andExpect(content().string(containsString("SUCCESS")))
            .andExpect(content().string(containsString("Request timed out")))
            .andExpect(content().string(containsString("<td>350</td>")))
            .andExpect(content().string(not(containsString("No checks yet."))))
            .andReturn()
        val history = result.response.contentAsString
            .substringAfter("<h2>Latest checks</h2>")
            .substringBefore("<h2>Incidents</h2>")
        assertTrue(history.indexOf(newestTime.toString()) < history.indexOf(olderTime.toString()))
    }

    @Test
    fun `card displays open and resolved incidents`() {
        val service = existingService()
        `when`(repository.findById(7)).thenReturn(Optional.of(service))
        `when`(incidentRepository.findAllByServiceIdOrderByStartedAtDesc(7)).thenReturn(listOf(
            IncidentEntity(id = 22, service = service, startedAt = Instant.parse("2026-01-02T12:00:00Z")),
            IncidentEntity(id = 21, service = service, startedAt = Instant.parse("2026-01-01T12:00:00Z"),
                resolvedAt = Instant.parse("2026-01-01T12:05:00Z"))
        ))
        mockMvc.perform(get("/service/7"))
            .andExpect(status().isOk)
            .andExpect(content().string(containsString("OPEN")))
            .andExpect(content().string(containsString("RESOLVED")))
            .andExpect(content().string(containsString("2026-01-01T12:05:00Z")))
            .andExpect(content().string(not(containsString("No incidents yet."))))
        verify(incidentRepository).findAllByServiceIdOrderByStartedAtDesc(7)
    }

    @Test
    fun `missing service returns 404 without loading histories`() {
        `when`(repository.findById(999)).thenReturn(Optional.empty())
        mockMvc.perform(get("/service/999")).andExpect(status().isNotFound)
        verifyNoInteractions(checkResultRepository, incidentRepository)
    }

    @Test
    fun `service name in list links to card`() {
        `when`(repository.findAllByOrderByNameAsc()).thenReturn(listOf(existingService()))
        mockMvc.perform(get("/service"))
            .andExpect(status().isOk)
            .andExpect(content().string(containsString("href=\"/service/7\">API</a>")))
    }

    @Test
    fun `card escapes service names and check error messages`() {
        val service = existingService().apply { name = "<script>alert(1)</script>" }
        `when`(repository.findById(7)).thenReturn(Optional.of(service))
        `when`(checkResultRepository.findTop50ByServiceIdOrderByCheckedAtDesc(7)).thenReturn(listOf(
            CheckResultEntity(id = 12, service = service, result = CheckResultStatus.FAILURE,
                errorMessage = "<script>alert(2)</script>")
        ))
        mockMvc.perform(get("/service/7"))
            .andExpect(status().isOk)
            .andExpect(content().string(containsString("&lt;script&gt;alert(1)&lt;/script&gt;")))
            .andExpect(content().string(containsString("&lt;script&gt;alert(2)&lt;/script&gt;")))
            .andExpect(content().string(not(containsString("<script>"))))
    }

    @Test
    fun `mapping check history does not access lazy service relation`() {
        val lazyService = mock(MonitoredServiceEntity::class.java)
        `when`(checkResultRepository.findTop50ByServiceIdOrderByCheckedAtDesc(7)).thenReturn(listOf(
            CheckResultEntity(id = 12, service = lazyService, result = CheckResultStatus.FAILURE)
        ))
        val checks = checkResultService.findLatestByServiceId(7)
        assertEquals(CheckResultStatus.FAILURE, checks.single().result)
        verifyNoInteractions(lazyService)
    }

    private fun existingService() = MonitoredServiceEntity(
        id = 7, name = "API", url = "https://example.com/health", expectedStatusCode = 204,
        checkIntervalSeconds = 15, timeoutMs = 3000, maxResponseTimeMs = 800,
        nextCheckAt = Instant.parse("2026-01-01T12:00:00Z"),
        createdAt = Instant.parse("2026-01-01T11:00:00Z"),
        updatedAt = Instant.parse("2026-01-01T11:05:00Z")
    )
}
