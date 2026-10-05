package com.example.servicemonitor.controller

import com.example.servicemonitor.dto.request.CreateMonitoredServiceForm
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
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

@WebMvcTest(MonitoredServiceController::class, properties = ["spring.thymeleaf.cache=false"])
@Import(MonitoredServiceService::class)
class MonitoredServiceCreationTests {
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
            invocation.getArgument<MonitoredServiceEntity>(0).apply { id = 7 }
        }
    }

    @Test
    fun `form renders inputs with default settings`() {
        mockMvc.perform(get("/service/new"))
            .andExpect(status().isOk)
            .andExpect(view().name("service/create"))
            .andExpect(content().string(containsString("action=\"/service\"")))
            .andExpect(content().string(containsString("value=\"200\"")))
            .andExpect(content().string(containsString("value=\"5000\"")))
    }

    @Test
    fun `valid form saves settings and redirects to list`() {
        mockMvc.perform(post("/service")
            .param("name", "  API  ")
            .param("url", "  https://example.com/health  ")
            .param("expectedStatusCode", "204")
            .param("checkIntervalSeconds", "15")
            .param("timeoutMs", "3000")
            .param("maxResponseTimeMs", "800"))
            .andExpect(status().is3xxRedirection)
            .andExpect(redirectedUrl("/service"))

        val captor = ArgumentCaptor.forClass(MonitoredServiceEntity::class.java)
        verify(repository).saveAndFlush(captor.capture())
        val saved = captor.value
        assertEquals("API", saved.name)
        assertEquals("https://example.com/health", saved.url)
        assertEquals(204.toShort(), saved.expectedStatusCode)
        assertEquals(15, saved.checkIntervalSeconds)
        assertEquals(3000, saved.timeoutMs)
        assertEquals(800, saved.maxResponseTimeMs)
        assertEquals(ServiceStatus.UNKNOWN, saved.status)
        assertEquals(0, saved.consecutiveFailures)
        assertEquals(0, saved.consecutiveSuccesses)
        assertEquals(7L, saved.id)
        assertNull(saved.lastCheckedAt)
        assertNotNull(saved.nextCheckAt)
        assertTrue(!saved.updatedAt.isBefore(saved.createdAt))
    }

    @ParameterizedTest
    @ValueSource(strings = ["ftp://example.com", "/health", "https://", "https://example.com:70000", "http://bad host"])
    fun `invalid URL returns rendered form without saving`(url: String) {
        mockMvc.perform(post("/service").param("name", "API").param("url", url))
            .andExpect(status().isOk)
            .andExpect(view().name("service/create"))
            .andExpect(model().attributeHasErrors("form"))
            .andExpect(content().string(containsString("URL must be a valid HTTP or HTTPS address.")))
        verify(repository, never()).saveAndFlush(any(MonitoredServiceEntity::class.java))
    }

    @Test
    fun `invalid numeric settings and blank name are rejected`() {
        mockMvc.perform(post("/service")
            .param("name", " ")
            .param("url", "https://example.com")
            .param("expectedStatusCode", "600")
            .param("checkIntervalSeconds", "4")
            .param("timeoutMs", "0")
            .param("maxResponseTimeMs", "0"))
            .andExpect(status().isOk)
            .andExpect(model().attributeHasFieldErrors("form", "name", "expectedStatusCode",
                "checkIntervalSeconds", "timeoutMs", "maxResponseTimeMs"))
            .andExpect(content().string(containsString("Name is required.")))
            .andExpect(content().string(containsString("Expected status code must be between 100 and 599.")))
            .andExpect(content().string(containsString("Check interval must be at least 5 seconds.")))
            .andExpect(content().string(containsString("Timeout must be positive.")))
            .andExpect(content().string(containsString("Maximum response time must be positive.")))
        verify(repository, never()).saveAndFlush(any(MonitoredServiceEntity::class.java))
    }

    @Test
    fun `response time equal to timeout is rejected and preserves form values`() {
        mockMvc.perform(post("/service")
            .param("name", "API")
            .param("url", "https://example.com")
            .param("timeoutMs", "1000")
            .param("maxResponseTimeMs", "1000"))
            .andExpect(status().isOk)
            .andExpect(model().attributeHasErrors("form"))
            .andExpect(content().string(containsString("Maximum response time must be less than timeout.")))
            .andExpect(content().string(containsString("value=\"API\"")))
        verify(repository, never()).saveAndFlush(any(MonitoredServiceEntity::class.java))
    }

    @ParameterizedTest
    @ValueSource(strings = ["", "not-a-number", "2147483648"])
    fun `invalid numeric input redisplays form`(value: String) {
        mockMvc.perform(post("/service")
            .param("name", "API")
            .param("url", "https://example.com")
            .param("timeoutMs", value))
            .andExpect(status().isOk)
            .andExpect(view().name("service/create"))
            .andExpect(model().attributeHasFieldErrors("form", "timeoutMs"))
            .andExpect(content().string(containsString("Timeout must be a whole number of milliseconds.")))
        verify(repository, never()).saveAndFlush(any(MonitoredServiceEntity::class.java))
    }

    @Test
    fun `duplicate name and URL produce field errors`() {
        `when`(repository.existsByName("API")).thenReturn(true)
        `when`(repository.existsByUrl("https://example.com")).thenReturn(true)
        mockMvc.perform(post("/service").param("name", "API").param("url", "https://example.com"))
            .andExpect(status().isOk)
            .andExpect(model().attributeHasFieldErrors("form", "name", "url"))
            .andExpect(content().string(containsString("A service with this name already exists.")))
            .andExpect(content().string(containsString("A service with this URL already exists.")))
        verify(repository, never()).saveAndFlush(any(MonitoredServiceEntity::class.java))
    }

    @ParameterizedTest
    @CsvSource("monitored_services_name_key,name", "monitored_services_url_key,url")
    fun `duplicate created by concurrent request returns form with field error`(constraintName: String, field: String) {
        val cause = DatabaseConstraintViolationException(
            "Duplicate service", SQLException("Unique constraint violation", "23505"), constraintName
        )
        `when`(repository.saveAndFlush(any(MonitoredServiceEntity::class.java)))
            .thenThrow(DataIntegrityViolationException("Duplicate service", cause))
        mockMvc.perform(post("/service").param("name", "API").param("url", "https://example.com"))
            .andExpect(status().isOk)
            .andExpect(view().name("service/create"))
            .andExpect(model().attributeHasFieldErrors("form", field))
            .andExpect(content().string(containsString("already exists.")))
            .andExpect(content().string(containsString("value=\"API\"")))
        verify(repository).existsByName("API")
        verify(repository).existsByUrl("https://example.com")
    }

    @ParameterizedTest
    @MethodSource("invalidForms")
    fun `service rejects invalid forms without MVC`(form: CreateMonitoredServiceForm) {
        assertFailsWith<ConstraintViolationException> { monitoredServiceService.create(form) }
        verifyNoInteractions(repository)
    }

    @Test
    fun `other database constraint errors are not reported as duplicates`() {
        val cause = DatabaseConstraintViolationException(
            "Check constraint violation", SQLException("Check constraint violation", "23514"),
            "chk_monitored_services_timeout"
        )
        val exception = DataIntegrityViolationException("Check constraint violation", cause)
        `when`(repository.saveAndFlush(any(MonitoredServiceEntity::class.java))).thenThrow(exception)

        val thrown = assertFailsWith<DataIntegrityViolationException> {
            monitoredServiceService.create(CreateMonitoredServiceForm(name = "API", url = "https://example.com"))
        }
        assertSame(exception, thrown)
        verify(repository).existsByName("API")
        verify(repository).existsByUrl("https://example.com")
    }

    @Test
    fun `list links to creation form`() {
        `when`(repository.findAllByOrderByNameAsc()).thenReturn(emptyList())
        mockMvc.perform(get("/service"))
            .andExpect(status().isOk)
            .andExpect(content().string(containsString("href=\"/service/new\"")))
    }

    companion object {
        @JvmStatic
        fun invalidForms(): List<CreateMonitoredServiceForm> {
            val form = CreateMonitoredServiceForm(name = "API", url = "https://example.com")
            return listOf(
                form.copy(name = " "),
                form.copy(url = "ftp://example.com"),
                form.copy(expectedStatusCode = 600),
                form.copy(checkIntervalSeconds = 4),
                form.copy(timeoutMs = 0),
                form.copy(maxResponseTimeMs = 5000)
            )
        }
    }
}
