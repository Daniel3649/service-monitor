package com.example.servicemonitor.controller

import com.example.servicemonitor.service.IncidentService
import org.springframework.stereotype.Controller
import org.springframework.ui.Model
import org.springframework.web.bind.annotation.GetMapping

@Controller
class IncidentController(
    private val incidentService : IncidentService
) {

    @GetMapping("/incident")
    fun list(model : Model) : String {
        val incidents = incidentService.findAllSortedByStartedAt()

        model.addAttribute("incidents", incidents)

        return "incident/list"
    }
}
