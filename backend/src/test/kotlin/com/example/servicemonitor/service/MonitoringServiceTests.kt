package com.example.servicemonitor.service

import com.example.servicemonitor.config.MonitoringProperties
import com.example.servicemonitor.entity.MonitoredServiceEntity
import com.example.servicemonitor.repository.CheckResultRepository
import com.example.servicemonitor.repository.MonitoredServiceRepository
import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import org.junit.jupiter.api.Test
import org.mockito.Mockito.`when`
import org.mockito.Mockito.any
import org.mockito.Mockito.anyBoolean
import org.mockito.Mockito.anyCollection
import org.mockito.Mockito.anyLong
import org.mockito.Mockito.mock
import org.mockito.Mockito.times
import org.mockito.Mockito.verify
import org.mockito.Mockito.verifyNoInteractions
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.TransactionDefinition
import org.springframework.transaction.support.SimpleTransactionStatus
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.UUID
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class MonitoringServiceTests {
    @Test
    fun `interrupted check clears interruption for cleanup and restores it before returning`() {
        checkInterruptedCleanup(cleanupFails = false)
    }

    @Test
    fun `failed claim cleanup still restores interruption and stops processing`() {
        checkInterruptedCleanup(cleanupFails = true)
    }

    private fun checkInterruptedCleanup(cleanupFails: Boolean) {
        val now = Instant.parse("2026-09-30T12:00:00Z")
        val token = UUID.randomUUID()
        val claimed = MonitoredServiceEntity(id = 7, claimToken = token, claimedUntil = now.plusSeconds(10))
        val repository = mock(MonitoredServiceRepository::class.java)
        val httpCheckService = mock(HttpCheckService::class.java)
        val checkResults = mock(CheckResultRepository::class.java)
        val incidents = mock(IncidentService::class.java)
        val transactions = mock(PlatformTransactionManager::class.java)
        `when`(transactions.getTransaction(any(TransactionDefinition::class.java))).thenAnswer {
            assertFalse(Thread.currentThread().isInterrupted)
            SimpleTransactionStatus()
        }
        `when`(repository.claimNextDueService(
            any(Instant::class.java) ?: now,
            any(UUID::class.java) ?: token,
            anyLong(), anyCollection<Long>(), anyBoolean()
        )).thenReturn(claimed)
        `when`(httpCheckService.check(claimed)).thenAnswer {
            Thread.currentThread().interrupt()
            throw InterruptedException("Worker is stopping")
        }
        `when`(repository.releaseClaim(7, token)).thenAnswer {
            assertFalse(Thread.currentThread().isInterrupted)
            if (cleanupFails) throw IllegalStateException("Database unavailable during shutdown")
            1
        }
        val service = MonitoringService(
            repository, checkResults, httpCheckService, incidents, jacksonObjectMapper(),
            MonitoringProperties(3, 2), Clock.fixed(now, ZoneOffset.UTC), transactions
        )

        try {
            service.checkDueServices()
            assertTrue(Thread.currentThread().isInterrupted)
        } finally {
            Thread.interrupted()
        }

        verify(repository).releaseClaim(7, token)
        verify(httpCheckService, times(1)).check(claimed)
        verify(transactions, times(2)).getTransaction(any(TransactionDefinition::class.java))
        verifyNoInteractions(checkResults, incidents)
    }
}
