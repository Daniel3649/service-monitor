package com.example.servicemonitor.controller.api

import com.example.servicemonitor.dto.response.IncidentListItem
import com.example.servicemonitor.service.IncidentService
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

@RestController
@RequestMapping("/api/incidents")
class IncidentApiController(private val incidentService: IncidentService) {
    @GetMapping
    fun list(): List<IncidentListItem> = incidentService.findAllSortedByStartedAt()
}
