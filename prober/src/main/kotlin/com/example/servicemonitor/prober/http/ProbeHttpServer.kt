package com.example.servicemonitor.prober.http

import com.example.servicemonitor.prober.observability.ProbeMetrics
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.util.concurrent.Executors

class ProbeHttpServer(
    port: Int,
    private val metrics: ProbeMetrics,
    private val target: ControlledTarget,
) : AutoCloseable {
    private val requestExecutor = Executors.newVirtualThreadPerTaskExecutor()
    private val server = HttpServer.create(InetSocketAddress(port), 0)
    private val targetPath = Regex("^/target/(${ControlledTarget.TOKEN_PATTERN})$")

    val port: Int get() = server.address.port

    init {
        server.executor = requestExecutor
        server.createContext("/") { exchange ->
            exchange.use { handleRequest(it) }
        }
    }

    private fun handleRequest(exchange: HttpExchange) {
        if (exchange.requestMethod !in setOf("GET", "HEAD")) {
            exchange.responseHeaders.set("Allow", "GET, HEAD")
            respond(exchange, 405)
            return
        }

        when (exchange.requestURI.path) {
            "/metrics" -> respond(exchange, 200, metrics.render(), "text/plain; version=0.0.4; charset=utf-8")
            "/healthz" -> respond(exchange, 200, "{\"status\":\"ok\"}")
            else -> respondWithTargetState(exchange)
        }
    }

    private fun respondWithTargetState(exchange: HttpExchange) {
        val token = targetPath.matchEntire(exchange.requestURI.path)?.groupValues?.get(1)
        if (token == null) {
            respond(exchange, 404)
            return
        }

        exchange.responseHeaders.set("Cache-Control", "no-store")
        if (target.isUnavailable(token)) {
            respond(exchange, 503, "{\"status\":\"failure\"}")
        } else {
            respond(exchange, 200, "{\"status\":\"ok\"}")
        }
    }

    private fun respond(exchange: HttpExchange, status: Int, body: String = "", contentType: String = "application/json") {
        exchange.responseHeaders.set("Content-Type", contentType)
        val bytes = body.toByteArray(Charsets.UTF_8)
        if (exchange.requestMethod == "HEAD" || bytes.isEmpty()) {
            exchange.sendResponseHeaders(status, -1)
        } else {
            exchange.sendResponseHeaders(status, bytes.size.toLong())
            exchange.responseBody.write(bytes)
        }
    }

    fun start() = server.start()

    override fun close() {
        server.stop(0)
        requestExecutor.shutdownNow()
    }
}
