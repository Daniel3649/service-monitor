package com.example.servicemonitor.controller

import com.example.servicemonitor.service.MonitoredServiceService
import org.springframework.stereotype.Controller
import org.springframework.ui.Model
import org.springframework.web.bind.annotation.GetMapping

@Controller
class MonitoredServiceController(
    private val monitoredServiceService: MonitoredServiceService
) {
    @GetMapping("/service")
    fun list(model: Model): String {
        val services = monitoredServiceService.findAllByOrderByNameAsc()

        model.addAttribute("services", services)

        return "service/list"
    }
}
