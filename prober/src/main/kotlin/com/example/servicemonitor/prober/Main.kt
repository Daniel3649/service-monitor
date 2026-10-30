package com.example.servicemonitor.prober

import java.time.Instant
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutorCompletionService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.system.exitProcess

fun main(args: Array<String>) {
    require(args.all { it == "--once" }) { "Usage: service-monitor-business-prober [--once]" }
    val config = Config.fromEnv()
    val once = "--once" in args
    val log: ProbeLog = { event, fields -> println(json.writeValueAsString(mapOf(
        "timestamp" to Instant.now().toString(), "service.name" to "service-monitor-business-prober", "event" to event,
    ) + fields)) }
    val metrics = Metrics(config)
    val target = Target()
    val executor = Executors.newVirtualThreadPerTaskExecutor()
    val completed = ExecutorCompletionService<Int>(executor)
    val stopping = AtomicBoolean(false)
    val stopped = CountDownLatch(1)
    val hook = Thread {
        stopping.set(true)
        executor.shutdownNow()
        stopped.await(10, TimeUnit.SECONDS)
    }
    Runtime.getRuntime().addShutdownHook(hook)
    var exitCode = 0
    try {
        HttpApi(config).use { api -> ProbeServer(config.port, metrics, target).use { server ->
            server.start()
            val runner = Runner(config, api, metrics, target, log)
            log("prober_started", mapOf("port" to server.port, "once" to once))
            fun task(action: () -> Int) { completed.submit(java.util.concurrent.Callable {
                try { action() } catch (_: InterruptedException) { 0 } catch (error: Exception) {
                    log("prober_failed", mapOf("message" to error.message)); 1
                }
            }) }
            task {
                while (!stopping.get()) { runner.checkApi(); Thread.sleep(config.apiCheckIntervalMs) }
                0
            }
            task {
                var result = 0
                while (!stopping.get()) {
                    val success = runner.runCycle()
                    if (once) { result = if (success) 0 else 1; break }
                    Thread.sleep(config.cycleIntervalMs)
                }
                result
            }
            exitCode = completed.take().get()
            stopping.set(true)
            executor.shutdownNow()
            executor.awaitTermination(10, TimeUnit.SECONDS)
        } }
    } finally {
        executor.shutdownNow()
        try { Runtime.getRuntime().removeShutdownHook(hook) } catch (_: IllegalStateException) { /* JVM is stopping */ }
        try { log("prober_stopped", emptyMap()) } finally { stopped.countDown() }
    }
    if (exitCode != 0) exitProcess(exitCode)
}
