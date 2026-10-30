package com.example.servicemonitor.prober

import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

const val TOKEN_PATTERN = "[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}"

class Target {
    private val failed = ConcurrentHashMap.newKeySet<String>()
    fun fail(token: String) { failed.add(token) }
    fun recover(token: String) { failed.remove(token) }
    fun isFailed(token: String) = token in failed
}

class ProbeServer(port: Int, metrics: Metrics, target: Target) : AutoCloseable {
    private val executor = Executors.newVirtualThreadPerTaskExecutor()
    private val server = HttpServer.create(InetSocketAddress(port), 0)
    val port: Int get() = server.address.port

    init {
        val targetPath = Regex("^/target/($TOKEN_PATTERN)$")
        server.executor = executor
        server.createContext("/") { exchange -> exchange.use {
            val path = exchange.requestURI.path
            var status = 200
            var contentType = "application/json"
            val body = if (exchange.requestMethod !in setOf("GET", "HEAD")) {
                status = 405; exchange.responseHeaders.set("Allow", "GET, HEAD"); ""
            } else when (path) {
                "/metrics" -> { contentType = "text/plain; version=0.0.4; charset=utf-8"; metrics.render() }
                "/healthz" -> "{\"status\":\"ok\"}"
                else -> {
                    val token = targetPath.matchEntire(path)?.groupValues?.get(1)
                    if (token == null) { status = 404; "" } else {
                        val failed = target.isFailed(token)
                        metrics.recordTarget(failed)
                        status = if (failed) 503 else 200
                        exchange.responseHeaders.set("Cache-Control", "no-store")
                        "{\"status\":\"${if (failed) "failure" else "ok"}\"}"
                    }
                }
            }
            exchange.responseHeaders.set("Content-Type", contentType)
            val bytes = body.toByteArray(Charsets.UTF_8)
            if (exchange.requestMethod == "HEAD" || bytes.isEmpty()) exchange.sendResponseHeaders(status, -1)
            else { exchange.sendResponseHeaders(status, bytes.size.toLong()); exchange.responseBody.write(bytes) }
        } }
    }
    fun start() = server.start()
    override fun close() { server.stop(0); executor.shutdownNow() }
}
