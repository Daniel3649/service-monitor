package com.example.servicemonitor.controller.api

import com.example.servicemonitor.dto.response.CheckResultListItem
import com.example.servicemonitor.dto.response.IncidentListItem
import com.example.servicemonitor.entity.CheckResultStatus
import com.example.servicemonitor.entity.MonitoredServiceEntity
import com.example.servicemonitor.entity.ServiceStatus
import com.example.servicemonitor.repository.MonitoredServiceRepository
import com.example.servicemonitor.service.CheckResultService
import com.example.servicemonitor.service.IncidentService
import com.example.servicemonitor.service.MonitoredServiceService
import com.fasterxml.jackson.databind.ObjectMapper
import org.hamcrest.Matchers.containsString
import org.hamcrest.Matchers.not
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.Arguments
import org.junit.jupiter.params.provider.CsvSource
import org.junit.jupiter.params.provider.MethodSource
import org.junit.jupiter.params.provider.ValueSource
import org.mockito.Mockito.`when`
import org.mockito.Mockito.any
import org.mockito.Mockito.never
import org.mockito.Mockito.times
import org.mockito.Mockito.verify
import org.mockito.Mockito.verifyNoInteractions
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest
import org.springframework.context.annotation.Import
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.http.MediaType
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.content
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.sql.SQLException
import java.time.Instant
import java.util.Optional
import org.hibernate.exception.ConstraintViolationException as DatabaseConstraintViolationException

@WebMvcTest(
    controllers = [MonitoredServiceApiController::class, IncidentApiController::class],
    properties = ["build.version=test-build", "pod.name=api-test-pod", "app.version=runtime-tag"]
)
@Import(MonitoredServiceService::class)
@ActiveProfiles("app")
class MonitoredServiceApiTests {
    @Autowired private lateinit var mockMvc: MockMvc
    @Autowired private lateinit var objectMapper: ObjectMapper
    @MockitoBean private lateinit var repository: MonitoredServiceRepository
    @MockitoBean private lateinit var checkResultService: CheckResultService
    @MockitoBean private lateinit var incidentService: IncidentService

    @BeforeEach
    fun returnSavedService() {
        `when`(repository.saveAndFlush(any(MonitoredServiceEntity::class.java))).thenAnswer { invocation ->
            invocation.getArgument<MonitoredServiceEntity>(0).apply { if (id == null) id = 7 }
        }
    }

    @Test
    fun `list serializes summaries and nullable dates without exposing entities`() {
        `when`(repository.findAllByOrderByNameAsc()).thenReturn(listOf(service()))
        mockMvc.perform(get("/api/services"))
            .andExpect(status().isOk)
            .andExpect(header().string("X-App-Version", "test-build"))
            .andExpect(header().string("X-Pod-Name", "api-test-pod"))
            .andExpect(header().exists("X-Request-Id"))
            .andExpect(header().exists("X-Trace-Id"))
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
            .andExpect(jsonPath("$[0].id").value(7))
            .andExpect(jsonPath("$[0].name").value("API"))
            .andExpect(jsonPath("$[0].status").value("DOWN"))
            .andExpect(jsonPath("$[0].lastCheckedAt").value("2026-01-02T00:00:00Z"))
            .andExpect(jsonPath("$[0].claimToken").doesNotExist())
            .andExpect(jsonPath("$[0].timeoutMs").doesNotExist())
    }

    @Test
    fun `details returns settings and monitoring state`() {
        `when`(repository.findById(7)).thenReturn(Optional.of(service()))
        mockMvc.perform(get("/api/services/7"))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.expectedStatusCode").value(200))
            .andExpect(jsonPath("$.consecutiveFailures").value(3))
            .andExpect(jsonPath("$.nextCheckAt").value("2026-01-03T00:00:00Z"))
            .andExpect(jsonPath("$.claimToken").doesNotExist())
    }

    @Test
    fun `create returns generated ID location normalized values and defaults`() {
        mockMvc.perform(post("/api/services").contentType(MediaType.APPLICATION_JSON)
            .content("""{"name":"  API  ","url":"  https://example.com/health  ","id":999,"status":"UP"}"""))
            .andExpect(status().isCreated)
            .andExpect(header().string("Location", "/api/services/7"))
            .andExpect(jsonPath("$.id").value(7))
            .andExpect(jsonPath("$.name").value("API"))
            .andExpect(jsonPath("$.url").value("https://example.com/health"))
            .andExpect(jsonPath("$.expectedStatusCode").value(200))
            .andExpect(jsonPath("$.checkIntervalSeconds").value(5))
            .andExpect(jsonPath("$.timeoutMs").value(5000))
            .andExpect(jsonPath("$.maxResponseTimeMs").value(1000))
            .andExpect(jsonPath("$.status").value("UNKNOWN"))
            .andExpect(jsonPath("$.consecutiveFailures").value(0))
            .andExpect(jsonPath("$.lastCheckedAt").value(null as Any?))
    }

    @Test
    fun `update returns saved settings while preserving monitoring state`() {
        `when`(repository.findByIdForUpdate(7)).thenReturn(service())
        mockMvc.perform(put("/api/services/7").contentType(MediaType.APPLICATION_JSON)
            .content("""{"name":" API v2 ","url":" https://example.org ","expectedStatusCode":204,"checkIntervalSeconds":45,"timeoutMs":3000,"maxResponseTimeMs":800,"id":999,"status":"UP","consecutiveFailures":0}"""))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.id").value(7))
            .andExpect(jsonPath("$.name").value("API v2"))
            .andExpect(jsonPath("$.url").value("https://example.org"))
            .andExpect(jsonPath("$.expectedStatusCode").value(204))
            .andExpect(jsonPath("$.checkIntervalSeconds").value(45))
            .andExpect(jsonPath("$.timeoutMs").value(3000))
            .andExpect(jsonPath("$.maxResponseTimeMs").value(800))
            .andExpect(jsonPath("$.status").value("DOWN"))
            .andExpect(jsonPath("$.consecutiveFailures").value(3))
            .andExpect(jsonPath("$.nextCheckAt").value("2026-01-03T00:00:00Z"))
        verify(repository).existsByNameAndIdNot("API v2", 7)
        verify(repository).existsByUrlAndIdNot("https://example.org", 7)
    }

    @Test
    fun `delete returns 204 without a body`() {
        val existing = service()
        `when`(repository.findById(7)).thenReturn(Optional.of(existing))
        mockMvc.perform(delete("/api/services/7"))
            .andExpect(status().isNoContent)
            .andExpect(content().string(""))
        verify(repository).delete(existing)
    }

    @Test
    fun `repeated deletion returns JSON 404 without deleting twice`() {
        val existing = service()
        `when`(repository.findById(7)).thenReturn(Optional.of(existing), Optional.empty())
        mockMvc.perform(delete("/api/services/7"))
            .andExpect(status().isNoContent)
            .andExpect(content().string(""))
        mockMvc.perform(delete("/api/services/7"))
            .andExpect(status().isNotFound)
            .andExpect(jsonPath("$.code").value("SERVICE_NOT_FOUND"))
        verify(repository, times(1)).delete(existing)
    }

    @Test
    fun `checks return result status nullable values and ISO dates`() {
        `when`(repository.findById(7)).thenReturn(Optional.of(service()))
        `when`(checkResultService.findLatestByServiceId(7)).thenReturn(listOf(
            CheckResultListItem(11, Instant.parse("2026-01-02T00:00:00Z"), null, null, CheckResultStatus.FAILURE, "Timeout")
        ))
        mockMvc.perform(get("/api/services/7/checks"))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$[0].id").value(11))
            .andExpect(jsonPath("$[0].checkedAt").value("2026-01-02T00:00:00Z"))
            .andExpect(jsonPath("$[0].result").value("FAILURE"))
            .andExpect(jsonPath("$[0].httpStatusCode").value(null as Any?))
            .andExpect(jsonPath("$[0].errorMessage").value("Timeout"))
    }

    @Test
    fun `incident routes return flat summaries without nested entity data`() {
        val incidents = listOf(IncidentListItem(12, IncidentListItem.ServiceSummary(7, "API"), Instant.parse("2026-01-02T00:00:00Z"), null))
        `when`(repository.findById(7)).thenReturn(Optional.of(service()))
        `when`(incidentService.findByServiceId(7)).thenReturn(incidents)
        `when`(incidentService.findAllSortedByStartedAt()).thenReturn(incidents)
        for (path in listOf("/api/services/7/incidents", "/api/incidents")) {
            mockMvc.perform(get(path))
                .andExpect(status().isOk)
                .andExpect(jsonPath("$[0].id").value(12))
                .andExpect(jsonPath("$[0].serviceId").value(7))
                .andExpect(jsonPath("$[0].serviceName").value("API"))
                .andExpect(jsonPath("$[0].isOpen").value(true))
                .andExpect(jsonPath("$[0].resolvedAt").value(null as Any?))
                .andExpect(jsonPath("$[0].service").doesNotExist())
        }
    }

    @ParameterizedTest
    @ValueSource(strings = ["/api/services", "/api/incidents", "/api/services/7/checks", "/api/services/7/incidents"])
    fun `existing empty collections return arrays`(path: String) {
        `when`(repository.findById(7)).thenReturn(Optional.of(service()))
        mockMvc.perform(get(path)).andExpect(status().isOk).andExpect(content().json("[]"))
    }

    @ParameterizedTest
    @ValueSource(strings = ["/api/services/7", "/api/services/7/checks", "/api/services/7/incidents"])
    fun `unknown service returns JSON 404 before loading history`(path: String) {
        `when`(repository.findById(7)).thenReturn(Optional.empty())
        mockMvc.perform(get(path))
            .andExpect(status().isNotFound)
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
            .andExpect(jsonPath("$.status").value(404))
            .andExpect(jsonPath("$.code").value("SERVICE_NOT_FOUND"))
            .andExpect(jsonPath("$.fieldErrors").isEmpty())
        verifyNoInteractions(checkResultService, incidentService)
    }

    @Test
    fun `unknown service cannot be updated or deleted`() {
        mockMvc.perform(put("/api/services/7").contentType(MediaType.APPLICATION_JSON).content(validRequest))
            .andExpect(status().isNotFound).andExpect(jsonPath("$.code").value("SERVICE_NOT_FOUND"))
        mockMvc.perform(delete("/api/services/7"))
            .andExpect(status().isNotFound).andExpect(jsonPath("$.code").value("SERVICE_NOT_FOUND"))
        verify(repository, never()).saveAndFlush(any(MonitoredServiceEntity::class.java))
        verify(repository, never()).delete(any(MonitoredServiceEntity::class.java))
    }

    @ParameterizedTest
    @MethodSource("invalidFields")
    fun `validation errors point to editable fields without repository access`(field: String, value: Any, errorField: String) {
        val body = objectMapper.writeValueAsString(mapOf("name" to "API", "url" to "https://example.com", field to value))
        for (request in listOf(post("/api/services"), put("/api/services/7"))) {
            mockMvc.perform(request.contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isBadRequest)
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"))
                .andExpect(jsonPath("$.fieldErrors.$errorField[0]").isNotEmpty())
                .andExpect(jsonPath("$.fieldErrors.httpUrlValid").doesNotExist())
                .andExpect(jsonPath("$.fieldErrors.responseTimeWithinTimeout").doesNotExist())
        }
        verifyNoInteractions(repository)
    }

    @Test
    fun `omitted required fields return validation errors`() {
        mockMvc.perform(post("/api/services").contentType(MediaType.APPLICATION_JSON).content("{}"))
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"))
            .andExpect(jsonPath("$.fieldErrors.name[0]").isNotEmpty())
            .andExpect(jsonPath("$.fieldErrors.url[0]").isNotEmpty())
        verifyNoInteractions(repository)
    }

    @ParameterizedTest
    @ValueSource(strings = ["", "{", "null", "[]", "{\"name\":null,\"url\":\"https://example.com\"}", "{\"name\":\"API\",\"url\":\"https://example.com\",\"timeoutMs\":\"oops\"}", "{\"name\":\"API\",\"url\":\"https://example.com\",\"timeoutMs\":1.5}", "{\"name\":\"API\",\"url\":\"https://example.com\",\"timeoutMs\":null}", "{\"name\":\"API\",\"url\":\"https://example.com\",\"timeoutMs\":2147483648}"])
    fun `missing malformed or incorrectly typed JSON returns 400`(body: String) {
        mockMvc.perform(post("/api/services").contentType(MediaType.APPLICATION_JSON).content(body))
            .andExpect(status().isBadRequest)
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
            .andExpect(jsonPath("$.code").value("INVALID_JSON"))
        verifyNoInteractions(repository)
    }

    @Test
    fun `invalid path identifier returns a field error`() {
        for (request in listOf(
            get("/api/services/not-a-number"),
            delete("/api/services/not-a-number"),
            put("/api/services/not-a-number").contentType(MediaType.APPLICATION_JSON).content(validRequest)
        )) {
            mockMvc.perform(request)
                .andExpect(status().isBadRequest)
                .andExpect(jsonPath("$.code").value("INVALID_PARAMETER"))
                .andExpect(jsonPath("$.fieldErrors.id[0]").isNotEmpty())
        }
        verifyNoInteractions(repository)
    }

    @Test
    fun `prechecked duplicate name and URL return both field errors`() {
        `when`(repository.existsByName("API")).thenReturn(true)
        `when`(repository.existsByUrl("https://example.com")).thenReturn(true)
        `when`(repository.findByIdForUpdate(7)).thenReturn(service())
        `when`(repository.existsByNameAndIdNot("API", 7)).thenReturn(true)
        `when`(repository.existsByUrlAndIdNot("https://example.com", 7)).thenReturn(true)
        for (request in listOf(post("/api/services"), put("/api/services/7"))) {
            mockMvc.perform(request.contentType(MediaType.APPLICATION_JSON).content(validRequest))
                .andExpect(status().isConflict)
                .andExpect(jsonPath("$.status").value(409))
                .andExpect(jsonPath("$.code").value("DUPLICATE_SERVICE"))
                .andExpect(jsonPath("$.fieldErrors.name[0]").value("A service with this name already exists."))
                .andExpect(jsonPath("$.fieldErrors.url[0]").value("A service with this URL already exists."))
        }
        verify(repository, never()).saveAndFlush(any(MonitoredServiceEntity::class.java))
    }

    @ParameterizedTest
    @CsvSource("monitored_services_name_key,name", "monitored_services_url_key,url")
    fun `database unique races return a conflict on the matching field`(constraint: String, field: String) {
        `when`(repository.findByIdForUpdate(7)).thenReturn(service())
        `when`(repository.saveAndFlush(any(MonitoredServiceEntity::class.java))).thenThrow(databaseException("23505", constraint))
        for (request in listOf(post("/api/services"), put("/api/services/7"))) {
            mockMvc.perform(request.contentType(MediaType.APPLICATION_JSON).content(validRequest))
                .andExpect(status().isConflict)
                .andExpect(jsonPath("$.code").value("DUPLICATE_SERVICE"))
                .andExpect(jsonPath("$.fieldErrors.$field[0]").isNotEmpty())
                .andExpect(content().string(not(containsString("sensitive SQL"))))
        }
    }

    @ParameterizedTest
    @CsvSource("23514,chk_monitored_services_timeout", "23505,unrelated_unique_key", "23514,monitored_services_name_key")
    fun `other database failures remain generic 500 errors`(state: String, constraint: String) {
        `when`(repository.saveAndFlush(any(MonitoredServiceEntity::class.java))).thenThrow(databaseException(state, constraint))
        mockMvc.perform(post("/api/services").contentType(MediaType.APPLICATION_JSON).content(validRequest))
            .andExpect(status().isInternalServerError)
            .andExpect(header().exists("X-Trace-Id"))
            .andExpect(jsonPath("$.code").value("INTERNAL_ERROR"))
            .andExpect(jsonPath("$.fieldErrors").isEmpty())
            .andExpect(content().string(not(containsString("sensitive SQL"))))
    }

    @Test
    fun `unexpected API failure returns JSON without exception details`() {
        `when`(repository.findAllByOrderByNameAsc()).thenThrow(IllegalStateException("sensitive details"))
        val traceId = "4bf92f3577b34da6a3ce929d0e0e4736"
        mockMvc.perform(get("/api/services").header("traceparent", "00-$traceId-00f067aa0ba902b7-01"))
            .andExpect(status().isInternalServerError)
            .andExpect(header().string("X-App-Version", "test-build"))
            .andExpect(header().string("X-Pod-Name", "api-test-pod"))
            .andExpect(header().exists("X-Request-Id"))
            .andExpect(header().string("X-Trace-Id", traceId))
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
            .andExpect(jsonPath("$.code").value("INTERNAL_ERROR"))
            .andExpect(content().string(not(containsString("sensitive details"))))
    }

    private fun service() = MonitoredServiceEntity(
        id = 7, name = "API", url = "https://example.com", status = ServiceStatus.DOWN,
        consecutiveFailures = 3, lastCheckedAt = Instant.parse("2026-01-02T00:00:00Z"),
        nextCheckAt = Instant.parse("2026-01-03T00:00:00Z"), createdAt = Instant.parse("2026-01-01T00:00:00Z"),
        updatedAt = Instant.parse("2026-01-02T00:00:00Z")
    )

    private fun databaseException(state: String, constraint: String) = DataIntegrityViolationException(
        "sensitive SQL", DatabaseConstraintViolationException("sensitive SQL", SQLException("sensitive SQL", state), constraint)
    )

    companion object {
        private const val validRequest = """{"name":"API","url":"https://example.com"}"""

        @JvmStatic
        fun invalidFields(): List<Arguments> = listOf(
            Arguments.of("name", " ", "name"), Arguments.of("name", "x".repeat(101), "name"),
            Arguments.of("url", "", "url"), Arguments.of("url", "ftp://example.com", "url"),
            Arguments.of("url", "https://", "url"), Arguments.of("url", "https://example.com:70000", "url"),
            Arguments.of("url", "https://example.com/" + "x".repeat(2048), "url"),
            Arguments.of("expectedStatusCode", 99, "expectedStatusCode"), Arguments.of("expectedStatusCode", 600, "expectedStatusCode"),
            Arguments.of("checkIntervalSeconds", 4, "checkIntervalSeconds"), Arguments.of("timeoutMs", 0, "timeoutMs"),
            Arguments.of("maxResponseTimeMs", 0, "maxResponseTimeMs"), Arguments.of("maxResponseTimeMs", 5000, "maxResponseTimeMs")
        )
    }
}
