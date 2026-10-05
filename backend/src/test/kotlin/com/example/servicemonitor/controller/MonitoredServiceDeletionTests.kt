package com.example.servicemonitor.controller

import com.example.servicemonitor.entity.MonitoredServiceEntity
import com.example.servicemonitor.repository.MonitoredServiceRepository
import com.example.servicemonitor.service.CheckResultService
import com.example.servicemonitor.service.IncidentService
import com.example.servicemonitor.service.MonitoredServiceService
import org.hamcrest.Matchers.containsString
import org.junit.jupiter.api.Test
import org.mockito.Mockito.`when`
import org.mockito.Mockito.any
import org.mockito.Mockito.never
import org.mockito.Mockito.times
import org.mockito.Mockito.verify
import org.mockito.Mockito.verifyNoInteractions
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest
import org.springframework.context.annotation.Import
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.content
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.util.Optional

@WebMvcTest(MonitoredServiceController::class, properties = ["spring.thymeleaf.cache=false"])
@Import(MonitoredServiceService::class)
class MonitoredServiceDeletionTests {
    @MockitoBean
    private lateinit var repository: MonitoredServiceRepository

    @MockitoBean
    private lateinit var checkResultService: CheckResultService

    @MockitoBean
    private lateinit var incidentService: IncidentService

    @Autowired
    private lateinit var mockMvc: MockMvc

    @Test
    fun `delete removes service and redirects to list`() {
        val service = existingService()
        `when`(repository.findById(7)).thenReturn(Optional.of(service))
        mockMvc.perform(post("/service/7/delete"))
            .andExpect(status().is3xxRedirection)
            .andExpect(redirectedUrl("/service"))
        verify(repository).delete(service)
        verifyNoInteractions(checkResultService, incidentService)
    }

    @Test
    fun `missing service returns 404 without deletion`() {
        `when`(repository.findById(7)).thenReturn(Optional.empty())
        mockMvc.perform(post("/service/7/delete")).andExpect(status().isNotFound)
        verify(repository, never()).delete(any(MonitoredServiceEntity::class.java))
    }

    @Test
    fun `GET cannot delete a service`() {
        mockMvc.perform(get("/service/7/delete")).andExpect(status().isMethodNotAllowed)
        verifyNoInteractions(repository)
    }

    @Test
    fun `non-numeric identifier returns 400 without deletion`() {
        mockMvc.perform(post("/service/not-a-number/delete")).andExpect(status().isBadRequest)
        verifyNoInteractions(repository)
    }

    @Test
    fun `repeated deletion returns 404 and does not delete twice`() {
        val service = existingService()
        `when`(repository.findById(7)).thenReturn(Optional.of(service), Optional.empty())
        mockMvc.perform(post("/service/7/delete"))
            .andExpect(status().is3xxRedirection)
            .andExpect(redirectedUrl("/service"))
        mockMvc.perform(post("/service/7/delete")).andExpect(status().isNotFound)
        verify(repository, times(1)).delete(service)
    }

    @Test
    fun `card offers POST deletion for its own service`() {
        `when`(repository.findById(7)).thenReturn(Optional.of(existingService()))
        mockMvc.perform(get("/service/7"))
            .andExpect(status().isOk)
            .andExpect(content().string(containsString("action=\"/service/7/delete\" method=\"post\"")))
            .andExpect(content().string(containsString("Delete service")))
    }

    private fun existingService() = MonitoredServiceEntity(
        id = 7, name = "API", url = "https://example.com/health"
    )
}
