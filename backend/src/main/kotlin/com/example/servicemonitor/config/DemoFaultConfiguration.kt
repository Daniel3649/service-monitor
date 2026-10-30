package com.example.servicemonitor.config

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
data class DemoFaultProperties(val enabled: Boolean = false, val crudFailures: Boolean = false)

@Profile("app")
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(DemoFaultProperties::class)
class DemoFaultConfiguration {
    @Bean
    @ConditionalOnProperty(prefix = "app.demo", name = ["enabled"], havingValue = "true")
    fun demoCrudFailureInjector(properties: DemoFaultProperties) = DemoCrudFailureInjector(properties)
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
