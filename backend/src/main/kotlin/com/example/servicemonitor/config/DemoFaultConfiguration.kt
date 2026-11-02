package com.example.servicemonitor.config

import com.example.servicemonitor.metrics.IncidentOpened
import com.example.servicemonitor.metrics.IncidentResolved
import com.example.servicemonitor.metrics.ServiceOperationAttempted
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.boot.context.properties.ConfigurationProperties
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.context.annotation.Profile
import org.springframework.context.event.EventListener
import org.springframework.core.Ordered
import org.springframework.core.annotation.Order

@ConfigurationProperties(prefix = "app.demo")
data class DemoFaultProperties(
    val enabled: Boolean = false,
    val crudFailures: Boolean = false,
    val incidentOpenFailures: Boolean = false,
    val incidentResolveFailures: Boolean = false,
)

@Profile("app", "worker")
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(DemoFaultProperties::class)
class DemoFaultConfiguration {
    @Bean
    @Profile("app")
    @ConditionalOnProperty(prefix = "app.demo", name = ["enabled"], havingValue = "true")
    fun demoCrudFailureInjector(properties: DemoFaultProperties) = DemoCrudFailureInjector(properties)

    @Bean
    @Profile("worker")
    @ConditionalOnProperty(prefix = "app.demo", name = ["enabled"], havingValue = "true")
    fun demoIncidentFailureInjector(properties: DemoFaultProperties) = DemoIncidentFailureInjector(properties)
}

class DemoIncidentFailureInjector(private val properties: DemoFaultProperties) {
    @EventListener(IncidentOpened::class)
    @Order(Ordered.LOWEST_PRECEDENCE)
    fun onIncidentOpened() {
        if (properties.incidentOpenFailures) {
            throw IllegalStateException("Demonstration incident opening failure")
        }
    }

    @EventListener(IncidentResolved::class)
    @Order(Ordered.LOWEST_PRECEDENCE)
    fun onIncidentResolved() {
        if (properties.incidentResolveFailures) {
            throw IllegalStateException("Demonstration incident resolution failure")
        }
    }
}

class DemoCrudFailureInjector(private val properties: DemoFaultProperties) {
    @EventListener
    @Order(Ordered.LOWEST_PRECEDENCE)
    fun onServiceOperation(event: ServiceOperationAttempted) {
        if (properties.crudFailures) {
            throw IllegalStateException("Demonstration CRUD failure: ${event.operation}")
        }
    }
}
