package com.example.servicemonitor.service

import com.example.servicemonitor.dto.response.CheckResultListItem
import com.example.servicemonitor.entity.CheckResultEntity
import com.example.servicemonitor.entity.CheckResultStatus
import com.example.servicemonitor.entity.MonitoredServiceEntity
import com.example.servicemonitor.repository.CheckResultRepository
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule
import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import org.junit.jupiter.api.Test
import org.mockito.Mockito.`when`
import org.mockito.Mockito.mock
import org.mockito.Mockito.verify
import org.mockito.Mockito.verifyNoInteractions
import java.time.Instant
import kotlin.test.assertEquals

class CheckResultServiceTests {
    private val repository = mock(CheckResultRepository::class.java)
    private val service = CheckResultService(repository, jacksonObjectMapper().registerModule(JavaTimeModule()))

    @Test
    fun `mapping check history preserves ordering dates and nullable response data`() {
        val monitoredService = MonitoredServiceEntity(name = "API", url = "https://example.com")
        val newest = Instant.parse("2026-01-01T12:01:00Z")
        val older = Instant.parse("2026-01-01T12:00:00Z")
        `when`(repository.findTop50ByServiceIdOrderByCheckedAtDesc(7)).thenReturn(listOf(
            CheckResultEntity(id = 12, service = monitoredService, checkedAt = newest,
                result = CheckResultStatus.FAILURE, errorMessage = "Request timed out"),
            CheckResultEntity(id = 11, service = monitoredService, checkedAt = older,
                httpStatusCode = 204, responseTimeMs = 350, result = CheckResultStatus.SUCCESS)
        ))
        assertEquals(listOf(
            CheckResultListItem(12, newest, null, null, CheckResultStatus.FAILURE, "Request timed out"),
            CheckResultListItem(11, older, 204, 350, CheckResultStatus.SUCCESS, null)
        ), service.findLatestByServiceId(7))
        verify(repository).findTop50ByServiceIdOrderByCheckedAtDesc(7)
    }

    @Test
    fun `mapping check history does not access lazy service relation`() {
        val lazyService = mock(MonitoredServiceEntity::class.java)
        `when`(repository.findTop50ByServiceIdOrderByCheckedAtDesc(7)).thenReturn(listOf(
            CheckResultEntity(id = 12, service = lazyService, result = CheckResultStatus.FAILURE)
        ))
        val checks = service.findLatestByServiceId(7)
        assertEquals(CheckResultStatus.FAILURE, checks.single().result)
        verifyNoInteractions(lazyService)
    }
}
