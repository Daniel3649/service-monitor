package com.example.servicemonitor.controller

import com.example.servicemonitor.exception.MonitoredServiceNotFoundException
import com.example.servicemonitor.service.CheckResultService
import com.example.servicemonitor.service.IncidentService
import com.example.servicemonitor.service.MonitoredServiceService
import org.hamcrest.Matchers.containsString
import org.hamcrest.Matchers.not
import org.junit.jupiter.api.Test
import org.mockito.Mockito.`when`
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.content
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.view
import java.sql.SQLException

@WebMvcTest(MonitoredServiceController::class, properties = ["spring.thymeleaf.cache=false"])
class ExceptionControllerTests {
    @Autowired
    private lateinit var mockMvc: MockMvc

    @MockitoBean
    private lateinit var service: MonitoredServiceService

    @MockitoBean
    private lateinit var checkResultService: CheckResultService

    @MockitoBean
    private lateinit var incidentService: IncidentService

    @Test
    fun `unexpected exception returns a friendly page without exception details`() {
        `when`(service.findAllByOrderByNameAsc()).thenThrow(IllegalStateException("sensitive database details"))

        mockMvc.perform(get("/service"))
            .andExpect(status().isInternalServerError)
            .andExpect(view().name("error"))
            .andExpect(content().string(containsString("Something went wrong")))
            .andExpect(content().string(containsString("Please try again later.")))
            .andExpect(content().string(containsString("href=\"/service\"")))
            .andExpect(content().string(not(containsString("sensitive database details"))))
            .andExpect(content().string(not(containsString("IllegalStateException"))))
    }

    @Test
    fun `database exception returns the same generic page without SQL details`() {
        val exception = DataIntegrityViolationException(
            "sensitive SQL", SQLException("check constraint", "23514")
        )
        `when`(service.findAllByOrderByNameAsc()).thenThrow(exception)

        mockMvc.perform(get("/service"))
            .andExpect(status().isInternalServerError)
            .andExpect(view().name("error"))
            .andExpect(content().string(containsString("Please try again later.")))
            .andExpect(content().string(not(containsString("sensitive SQL"))))
            .andExpect(content().string(not(containsString("already exists"))))
    }

    @Test
    fun `missing service preserves 404 and displays the error page`() {
        `when`(service.findById(7)).thenThrow(MonitoredServiceNotFoundException(7))

        mockMvc.perform(get("/service/7"))
            .andExpect(status().isNotFound)
            .andExpect(view().name("error"))
            .andExpect(content().string(containsString("Something went wrong")))
    }

    @Test
    fun `invalid identifier preserves 400 and displays the error page`() {
        mockMvc.perform(get("/service/not-a-number"))
            .andExpect(status().isBadRequest)
            .andExpect(view().name("error"))
            .andExpect(content().string(containsString("Something went wrong")))
    }

    @Test
    fun `unsupported HTTP method remains 405`() {
        mockMvc.perform(delete("/service/7")).andExpect(status().isMethodNotAllowed)
    }
}
