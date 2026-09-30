package com.example.servicemonitor.scheduler

import com.example.servicemonitor.service.MonitoringService
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component

@Component
@ConditionalOnProperty(prefix = "app.scheduler", name = ["enabled"], havingValue = "true")
class CheckScheduler(
    private val monitoringService: MonitoringService
) {
    @Scheduled(fixedDelayString = "\${app.scheduler.poll-interval-ms}")
    fun run() {
        monitoringService.checkDueServices()
    }
}
