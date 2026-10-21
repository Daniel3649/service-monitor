package com.example.servicemonitor.config

import io.micrometer.prometheusmetrics.PrometheusMeterRegistry
import io.prometheus.metrics.exporter.httpserver.HTTPServer
import org.springframework.beans.factory.annotation.Value
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.context.annotation.Profile


@EnableConfigurationProperties(WorkerMetricsProperties::class)
@Profile("worker")
@Configuration(proxyBeanMethods = false)
class WorkerMetricsConfiguration {
    @Bean(destroyMethod = "close")
    fun workerMetricsServer(
        registry: PrometheusMeterRegistry,
        properties: WorkerMetricsProperties
    ) : HTTPServer = HTTPServer.builder()
        .hostname("0.0.0.0")
        .port(properties.port)
        .registry(registry.prometheusRegistry)
        .buildAndStart()
}
