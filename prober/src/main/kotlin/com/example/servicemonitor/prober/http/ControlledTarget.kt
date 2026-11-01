package com.example.servicemonitor.prober.http

import java.util.concurrent.ConcurrentHashMap

class ControlledTarget {
    private val unavailableTokens = ConcurrentHashMap.newKeySet<String>()

    fun markUnavailable(token: String) {
        unavailableTokens.add(token)
    }

    fun markHealthy(token: String) {
        unavailableTokens.remove(token)
    }

    fun isUnavailable(token: String): Boolean = token in unavailableTokens

    companion object {
        const val TOKEN_PATTERN = "[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}"
    }
}
