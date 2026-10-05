package com.example.servicemonitor

import org.junit.jupiter.api.Test
import org.springframework.boot.test.context.SpringBootTest

@SpringBootTest(properties = [
    "spring.thymeleaf.cache=false",
    "app.monitoring.failure-threshold=3",
    "app.monitoring.recovery-threshold=2"
])
class ServiceMonitorApplicationTests {

    @Test
    fun contextLoads() {
    }

}
