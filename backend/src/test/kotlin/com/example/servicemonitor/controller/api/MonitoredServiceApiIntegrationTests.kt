package com.example.servicemonitor.controller.api

import com.example.servicemonitor.entity.MonitoredServiceEntity
import com.example.servicemonitor.repository.MonitoredServiceRepository
import com.fasterxml.jackson.databind.ObjectMapper
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable
import org.mockito.Mockito.doReturn
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.http.MediaType
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.content
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@EnabledIfEnvironmentVariable(named = "MONITORING_TEST_DB_URL", matches = "jdbc:postgresql:.*")
@SpringBootTest(properties = [
    "spring.datasource.url=\${MONITORING_TEST_DB_URL}",
    "spring.datasource.username=monitoring_test",
    "spring.datasource.password=monitoring_test",
    "spring.thymeleaf.cache=false",
    "app.monitoring.failure-threshold=3",
    "app.monitoring.recovery-threshold=2",
    "app.monitoring.claim-grace-ms=5000",
    "app.scheduler.enabled=false"
])
@AutoConfigureMockMvc
class MonitoredServiceApiIntegrationTests {
    @Autowired private lateinit var mockMvc: MockMvc
    @Autowired private lateinit var objectMapper: ObjectMapper
    @MockitoSpyBean private lateinit var repository: MonitoredServiceRepository

    @BeforeEach
    fun clearServices() {
        repository.deleteAll()
    }

    @Test
    fun `JSON CRUD persists generated IDs and settings in PostgreSQL`() {
        val created = mockMvc.perform(post("/api/services").contentType(MediaType.APPLICATION_JSON)
            .content("""{"name":" API ","url":" https://example.com "}"""))
            .andExpect(status().isCreated)
            .andExpect(jsonPath("$.name").value("API"))
            .andExpect(jsonPath("$.status").value("UNKNOWN"))
            .andReturn().response
        val id = objectMapper.readTree(created.contentAsString).get("id").asLong()
        assertTrue(id > 0)
        assertEquals("/api/services/$id", created.getHeader("Location"))
        assertEquals("https://example.com", repository.findById(id).orElseThrow().url)

        mockMvc.perform(get("/api/services/$id"))
            .andExpect(status().isOk).andExpect(jsonPath("$.id").value(id))
        for (collection in listOf("checks", "incidents")) {
            mockMvc.perform(get("/api/services/$id/$collection"))
                .andExpect(status().isOk).andExpect(content().json("[]"))
        }
        mockMvc.perform(put("/api/services/$id").contentType(MediaType.APPLICATION_JSON)
            .content("""{"name":"API v2","url":"https://example.org","timeoutMs":3000,"maxResponseTimeMs":800}"""))
            .andExpect(status().isOk).andExpect(jsonPath("$.id").value(id))
            .andExpect(jsonPath("$.timeoutMs").value(3000))
        assertEquals("API v2", repository.findById(id).orElseThrow().name)
        mockMvc.perform(delete("/api/services/$id"))
            .andExpect(status().isNoContent).andExpect(content().string(""))
        assertTrue(repository.findById(id).isEmpty)
        mockMvc.perform(get("/api/services/$id/checks"))
            .andExpect(status().isNotFound).andExpect(jsonPath("$.code").value("SERVICE_NOT_FOUND"))
    }

    @Test
    fun `stale prechecks still map real PostgreSQL unique failures to 409`() {
        repository.saveAndFlush(MonitoredServiceEntity(name = "API", url = "https://example.com"))
        doReturn(false).`when`(repository).existsByName("API")
        doReturn(false).`when`(repository).existsByUrl("https://example.com")
        mockMvc.perform(post("/api/services").contentType(MediaType.APPLICATION_JSON)
            .content("""{"name":"API","url":"https://example.com"}"""))
            .andExpect(status().isConflict)
            .andExpect(jsonPath("$.code").value("DUPLICATE_SERVICE"))
            .andExpect(jsonPath("$.fieldErrors.name[0]").isNotEmpty())
        assertEquals(1L, repository.count())
    }
}
