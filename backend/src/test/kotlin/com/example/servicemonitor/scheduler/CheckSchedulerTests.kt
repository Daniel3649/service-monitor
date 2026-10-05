package com.example.servicemonitor.scheduler

import com.example.servicemonitor.config.SchedulingConfiguration
import com.example.servicemonitor.service.MonitoringService
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import org.mockito.Mockito.doAnswer
import org.mockito.Mockito.mock
import org.mockito.Mockito.timeout
import org.mockito.Mockito.verify
import org.mockito.Mockito.verifyNoInteractions
import org.springframework.boot.test.context.runner.ApplicationContextRunner
import org.springframework.core.env.StandardEnvironment
import org.springframework.scheduling.annotation.ScheduledAnnotationBeanPostProcessor
import org.springframework.scheduling.config.FixedDelayTask
import java.time.Duration
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CheckSchedulerTests {
    private val monitoringService = mock(MonitoringService::class.java)
    private val runner = ApplicationContextRunner()
        .withUserConfiguration(SchedulingConfiguration::class.java, CheckScheduler::class.java)
        .withBean(MonitoringService::class.java, { monitoringService })
        .withInitializer { context ->
            context.environment.propertySources.remove(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME)
            context.environment.propertySources.remove(StandardEnvironment.SYSTEM_PROPERTIES_PROPERTY_SOURCE_NAME)
        }

    @Test
    fun `disabled scheduler registers no task`() {
        runner.withPropertyValues("app.scheduler.enabled=false").run { context ->
            assertNull(context.startupFailure)
            assertTrue(context.getBeansOfType(CheckScheduler::class.java).isEmpty())
            assertTrue(context.getBean(ScheduledAnnotationBeanPostProcessor::class.java).scheduledTasks.isEmpty())
            verifyNoInteractions(monitoringService)
        }
    }

    @Test
    fun `scheduler stays disabled when flag is absent`() {
        runner.run { context ->
            assertNull(context.startupFailure)
            assertTrue(context.getBeansOfType(CheckScheduler::class.java).isEmpty())
            verifyNoInteractions(monitoringService)
        }
    }

    @Test
    fun `enabled scheduler repeatedly checks services using configured fixed delay`() {
        runner.withPropertyValues(
            "app.scheduler.enabled=true",
            "app.scheduler.poll-interval-ms=25"
        ).run { context ->
            assertNull(context.startupFailure)
            assertNotNull(context.getBean(CheckScheduler::class.java))
            val scheduledTask = context.getBean(ScheduledAnnotationBeanPostProcessor::class.java)
                .scheduledTasks.single().task
            assertEquals(Duration.ofMillis(25), assertIs<FixedDelayTask>(scheduledTask).intervalDuration)
            verify(monitoringService, timeout(2000).atLeast(2)).checkDueServices()
        }
    }

    @Test
    fun `next check waits for previous check to finish and then waits fixed delay`() {
        val firstStarted = CountDownLatch(1)
        val releaseFirst = CountDownLatch(1)
        val secondStarted = CountDownLatch(1)
        val calls = AtomicInteger()
        val firstFinishedAt = AtomicLong()
        val secondStartedAt = AtomicLong()
        doAnswer {
            when (calls.incrementAndGet()) {
                1 -> {
                    firstStarted.countDown()
                    releaseFirst.await(2, TimeUnit.SECONDS)
                    firstFinishedAt.set(System.nanoTime())
                }
                2 -> {
                    secondStartedAt.set(System.nanoTime())
                    secondStarted.countDown()
                }
            }
            null
        }.`when`(monitoringService).checkDueServices()

        runner.withPropertyValues(
            "app.scheduler.enabled=true",
            "app.scheduler.poll-interval-ms=50"
        ).run { context ->
            assertNull(context.startupFailure)
            try {
                assertTrue(firstStarted.await(2, TimeUnit.SECONDS))
                assertEquals(1, calls.get())
                assertEquals(1L, secondStarted.count)
                releaseFirst.countDown()
                assertTrue(secondStarted.await(2, TimeUnit.SECONDS))
                assertTrue(secondStartedAt.get() - firstFinishedAt.get() >= TimeUnit.MILLISECONDS.toNanos(50))
            } finally {
                releaseFirst.countDown()
            }
        }
    }

    @Test
    fun `failed check does not prevent subsequent scheduled checks`() {
        val calls = AtomicInteger()
        doAnswer {
            if (calls.incrementAndGet() == 1) throw IllegalStateException("Simulated check failure")
            null
        }.`when`(monitoringService).checkDueServices()

        runner.withPropertyValues(
            "app.scheduler.enabled=true",
            "app.scheduler.poll-interval-ms=25"
        ).run { context ->
            assertNull(context.startupFailure)
            verify(monitoringService, timeout(2000).atLeast(2)).checkDueServices()
        }
    }

    @ParameterizedTest
    @ValueSource(strings = ["0", "-1", "invalid"])
    fun `enabled scheduler rejects invalid poll interval`(interval: String) {
        runner.withPropertyValues(
            "app.scheduler.enabled=true",
            "app.scheduler.poll-interval-ms=$interval"
        ).run { context -> assertNotNull(context.startupFailure) }
    }
}
