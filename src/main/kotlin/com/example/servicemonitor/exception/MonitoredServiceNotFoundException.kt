package com.example.servicemonitor.exception

import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.ResponseStatus

@ResponseStatus(HttpStatus.NOT_FOUND)
class MonitoredServiceNotFoundException(id: Long) : RuntimeException("Service $id was not found.")
