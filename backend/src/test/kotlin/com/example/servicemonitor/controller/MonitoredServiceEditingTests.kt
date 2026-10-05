package com.example.servicemonitor.controller

import com.example.servicemonitor.dto.request.UpdateMonitoredServiceForm
import com.example.servicemonitor.entity.MonitoredServiceEntity
import com.example.servicemonitor.entity.ServiceStatus
import com.example.servicemonitor.repository.MonitoredServiceRepository
import com.example.servicemonitor.service.CheckResultService
import com.example.servicemonitor.service.IncidentService
import com.example.servicemonitor.service.MonitoredServiceService
import jakarta.validation.ConstraintViolationException
import org.hamcrest.Matchers.containsString
import org.hibernate.exception.ConstraintViolationException as DatabaseConstraintViolationException
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.junit.jupiter.params.provider.MethodSource
import org.junit.jupiter.params.provider.ValueSource
import org.mockito.ArgumentCaptor
import org.mockito.Mockito.`when`
import org.mockito.Mockito.any
import org.mockito.Mockito.never
import org.mockito.Mockito.verify
import org.mockito.Mockito.verifyNoInteractions
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest
import org.springframework.context.annotation.Import
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.content
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.model
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.view
import java.sql.SQLException
import java.time.Instant
import java.util.Optional
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertSame
import kotlin.test.assertTrue

@WebMvcTest(MonitoredServiceController::class, properties = ["spring.thymeleaf.cache=false"])
@Import(MonitoredServiceService::class)
class MonitoredServiceEditingTests {
    @MockitoBean
    private lateinit var repository: MonitoredServiceRepository

    @MockitoBean
    private lateinit var checkResultService: CheckResultService

    @MockitoBean
    private lateinit var incidentService: IncidentService

    @Autowired
    private lateinit var mockMvc: MockMvc

    @Autowired
    private lateinit var monitoredServiceService: MonitoredServiceService

    @BeforeEach
    fun returnSavedService() {
        `when`(repository.saveAndFlush(any(MonitoredServiceEntity::class.java))).thenAnswer { invocation ->
            invocation.getArgument<MonitoredServiceEntity>(0)
        }
    }

    @Test
    fun `edit form renders existing settings`() {
        `when`(repository.findById(7)).thenReturn(Optional.of(existingService()))
        mockMvc.perform(get("/service/7/edit"))
            .andExpect(status().isOk)
            .andExpect(view().name("service/edit"))
            .andExpect(model().attribute("serviceId", 7L))
            .andExpect(model().attribute("form", UpdateMonitoredServiceForm(
                name = "API", url = "https://example.com", expectedStatusCode = 204,
                checkIntervalSeconds = 15, timeoutMs = 3000, maxResponseTimeMs = 800
            )))
            .andExpect(content().string(containsString("action=\"/service/7\"")))
            .andExpect(content().string(containsString("value=\"API\"")))
            .andExpect(content().string(containsString("value=\"204\"")))
    }

    @Test
    fun `update changes settings on existing entity and preserves monitoring data`() {
        val existing = existingService()
        val previousUpdatedAt = existing.updatedAt
        `when`(repository.findByIdForUpdate(7)).thenReturn(existing)
        mockMvc.perform(post("/service/7")
            .param("name", "  API v2  ")
            .param("url", "  https://example.org/health  ")
            .param("expectedStatusCode", "205")
            .param("checkIntervalSeconds", "45")
            .param("timeoutMs", "3500")
            .param("maxResponseTimeMs", "900")
            .param("id", "999")
            .param("status", "UP")
            .param("consecutiveFailures", "0")
            .param("nextCheckAt", "2099-01-01T00:00:00Z"))
            .andExpect(status().is3xxRedirection)
            .andExpect(redirectedUrl("/service/7"))

        val captor = ArgumentCaptor.forClass(MonitoredServiceEntity::class.java)
        verify(repository).saveAndFlush(captor.capture())
        val saved = captor.value
        assertSame(existing, saved)
        assertEquals("API v2", saved.name)
        assertEquals("https://example.org/health", saved.url)
        assertEquals(205.toShort(), saved.expectedStatusCode)
        assertEquals(45, saved.checkIntervalSeconds)
        assertEquals(3500, saved.timeoutMs)
        assertEquals(900, saved.maxResponseTimeMs)
        assertEquals(7L, saved.id)
        assertEquals(ServiceStatus.DOWN, saved.status)
        assertEquals(3, saved.consecutiveFailures)
        assertEquals(0, saved.consecutiveSuccesses)
        assertEquals(Instant.parse("2020-01-03T00:00:00Z"), saved.lastCheckedAt)
        assertEquals(Instant.parse("2020-01-04T00:00:00Z"), saved.nextCheckAt)
        assertEquals(Instant.parse("2020-01-01T00:00:00Z"), saved.createdAt)
        assertTrue(saved.updatedAt.isAfter(previousUpdatedAt))
    }

    @Test
    fun `unchanged name and URL are allowed by excluding current ID`() {
        val existing = existingService()
        `when`(repository.findByIdForUpdate(7)).thenReturn(existing)
        mockMvc.perform(post("/service/7").param("name", "API").param("url", "https://example.com"))
            .andExpect(status().is3xxRedirection)
            .andExpect(redirectedUrl("/service/7"))
        verify(repository).existsByNameAndIdNot("API", 7)
        verify(repository).existsByUrlAndIdNot("https://example.com", 7)
        verify(repository, never()).existsByName("API")
        verify(repository, never()).existsByUrl("https://example.com")
        verify(repository).saveAndFlush(existing)
    }

    @Test
    fun `duplicates return edit form without changing entity`() {
        val existing = existingService()
        `when`(repository.findByIdForUpdate(7)).thenReturn(existing)
        `when`(repository.existsByNameAndIdNot("Other", 7)).thenReturn(true)
        `when`(repository.existsByUrlAndIdNot("https://other.example", 7)).thenReturn(true)
        mockMvc.perform(post("/service/7")
            .param("name", "Other").param("url", "https://other.example"))
            .andExpect(status().isOk)
            .andExpect(view().name("service/edit"))
            .andExpect(model().attributeHasFieldErrors("form", "name", "url"))
            .andExpect(content().string(containsString("action=\"/service/7\"")))
            .andExpect(content().string(containsString("value=\"Other\"")))
            .andExpect(content().string(containsString("A service with this name already exists.")))
            .andExpect(content().string(containsString("A service with this URL already exists.")))
        assertEquals("API", existing.name)
        assertEquals("https://example.com", existing.url)
        verify(repository, never()).saveAndFlush(any(MonitoredServiceEntity::class.java))
    }

    @Test
    fun `invalid settings preserve entered values and form target`() {
        mockMvc.perform(post("/service/7")
            .param("name", "Edited API").param("url", "ftp://example.com")
            .param("expectedStatusCode", "600").param("checkIntervalSeconds", "4")
            .param("timeoutMs", "1000").param("maxResponseTimeMs", "1000"))
            .andExpect(status().isOk)
            .andExpect(view().name("service/edit"))
            .andExpect(model().attributeHasErrors("form"))
            .andExpect(content().string(containsString("action=\"/service/7\"")))
            .andExpect(content().string(containsString("value=\"Edited API\"")))
            .andExpect(content().string(containsString("URL must be a valid HTTP or HTTPS address.")))
            .andExpect(content().string(containsString("Maximum response time must be less than timeout.")))
        verifyNoInteractions(repository)
    }

    @ParameterizedTest
    @ValueSource(strings = ["", "not-a-number", "2147483648"])
    fun `invalid numeric input redisplays edit form`(value: String) {
        mockMvc.perform(post("/service/7")
            .param("name", "API").param("url", "https://example.com").param("timeoutMs", value))
            .andExpect(status().isOk)
            .andExpect(view().name("service/edit"))
            .andExpect(model().attributeHasFieldErrors("form", "timeoutMs"))
            .andExpect(content().string(containsString("action=\"/service/7\"")))
            .andExpect(content().string(containsString("Timeout must be a whole number of milliseconds.")))
        verifyNoInteractions(repository)
    }

    @Test
    fun `edit form returns 404 for missing service`() {
        `when`(repository.findById(7)).thenReturn(Optional.empty())
        mockMvc.perform(get("/service/7/edit")).andExpect(status().isNotFound)
    }

    @Test
    fun `update returns 404 for missing service`() {
        `when`(repository.findByIdForUpdate(7)).thenReturn(null)
        mockMvc.perform(post("/service/7").param("name", "API").param("url", "https://example.com"))
            .andExpect(status().isNotFound)
        verify(repository, never()).saveAndFlush(any(MonitoredServiceEntity::class.java))
    }

    @ParameterizedTest
    @CsvSource("monitored_services_name_key,name", "monitored_services_url_key,url")
    fun `concurrent duplicate returns edit form with field error`(constraintName: String, field: String) {
        `when`(repository.findByIdForUpdate(7)).thenReturn(existingService())
        val cause = DatabaseConstraintViolationException(
            "Duplicate service", SQLException("Unique constraint violation", "23505"), constraintName
        )
        `when`(repository.saveAndFlush(any(MonitoredServiceEntity::class.java)))
            .thenThrow(DataIntegrityViolationException("Duplicate service", cause))
        mockMvc.perform(post("/service/7").param("name", "API").param("url", "https://example.com"))
            .andExpect(status().isOk)
            .andExpect(view().name("service/edit"))
            .andExpect(model().attributeHasFieldErrors("form", field))
            .andExpect(content().string(containsString("already exists.")))
            .andExpect(content().string(containsString("value=\"API\"")))
        verify(repository).existsByNameAndIdNot("API", 7)
        verify(repository).existsByUrlAndIdNot("https://example.com", 7)
    }

    @ParameterizedTest
    @MethodSource("invalidForms")
    fun `service validates updates without MVC`(form: UpdateMonitoredServiceForm) {
        assertFailsWith<ConstraintViolationException> { monitoredServiceService.update(7, form) }
        verifyNoInteractions(repository)
    }

    @Test
    fun `list has edit link for each service`() {
        `when`(repository.findAllByOrderByNameAsc()).thenReturn(listOf(existingService()))
        mockMvc.perform(get("/service"))
            .andExpect(status().isOk)
            .andExpect(content().string(containsString("href=\"/service/7/edit\"")))
    }

    private fun existingService() = MonitoredServiceEntity(
        id = 7, name = "API", url = "https://example.com", expectedStatusCode = 204,
        checkIntervalSeconds = 15, timeoutMs = 3000, maxResponseTimeMs = 800,
        status = ServiceStatus.DOWN, consecutiveFailures = 3,
        lastCheckedAt = Instant.parse("2020-01-03T00:00:00Z"),
        nextCheckAt = Instant.parse("2020-01-04T00:00:00Z"),
        createdAt = Instant.parse("2020-01-01T00:00:00Z"),
        updatedAt = Instant.parse("2020-01-02T00:00:00Z")
    )

    companion object {
        @JvmStatic
        fun invalidForms(): List<UpdateMonitoredServiceForm> {
            val form = UpdateMonitoredServiceForm(name = "API", url = "https://example.com")
            return listOf(
                form.copy(name = " "), form.copy(url = "ftp://example.com"),
                form.copy(expectedStatusCode = 600), form.copy(checkIntervalSeconds = 4),
                form.copy(timeoutMs = 0), form.copy(maxResponseTimeMs = 5000)
            )
        }
    }
}
