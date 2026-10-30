package com.example.servicemonitor.prober

import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutorCompletionService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.system.exitProcess

fun main(args: Array<String>) {
    require(args.all { it == "--once" }) { "Usage: service-monitor-business-prober [--once]" }
    val application = ProberApplication(ProberConfig.fromEnv(), ProbeLogger.stdout())
    val exitCode = application.run(runOnce = "--once" in args)
    if (exitCode != 0) exitProcess(exitCode)
}

private class ProberApplication(private val config: ProberConfig, private val logger: ProbeLogger) {
    private val workers = Executors.newVirtualThreadPerTaskExecutor()
    private val completedLoops = ExecutorCompletionService<Int>(workers)
    private val stopping = AtomicBoolean(false)
    private val stopped = CountDownLatch(1)

    fun run(runOnce: Boolean): Int {
        val shutdownHook = Thread {
            stopLoops()
            stopped.await(10, TimeUnit.SECONDS)
        }
        Runtime.getRuntime().addShutdownHook(shutdownHook)

        return try {
            val metrics = ProbeMetrics()
            val target = ControlledTarget()
            HttpServiceMonitorApi(config).use { api ->
                ProbeHttpServer(config.port, metrics, target).use { server ->
                    server.start()
                    logger.log("prober_started", "port" to server.port, "once" to runOnce)
                    val probe = BusinessProbe(config, api, metrics, target, logger)
                    startLoop { checkApiUntilStopped(probe) }
                    startLoop { runBusinessCycles(probe, runOnce) }
                    val exitCode = completedLoops.take().get()
                    stopLoops()
                    workers.awaitTermination(10, TimeUnit.SECONDS)
                    exitCode
                }
            }
        } finally {
            stopLoops()
            try {
                Runtime.getRuntime().removeShutdownHook(shutdownHook)
            } catch (_: IllegalStateException) {
                // A signal has already started JVM shutdown.
            }
            try {
                logger.log("prober_stopped")
            } finally {
                stopped.countDown()
            }
        }
    }

    private fun checkApiUntilStopped(probe: BusinessProbe): Int {
        while (!stopping.get()) {
            probe.checkApiAvailability()
            Thread.sleep(config.apiCheckIntervalMs)
        }
        return 0
    }

    private fun runBusinessCycles(probe: BusinessProbe, runOnce: Boolean): Int {
        while (!stopping.get()) {
            val succeeded = probe.runCycle()
            if (runOnce) return if (succeeded) 0 else 1
            Thread.sleep(config.cycleIntervalMs)
        }
        return 0
    }

    private fun startLoop(action: () -> Int) {
        completedLoops.submit(Callable {
            try {
                action()
            } catch (_: InterruptedException) {
                0
            } catch (error: Exception) {
                logger.log("prober_failed", "message" to error.message)
                1
            }
        })
    }

    private fun stopLoops() {
        stopping.set(true)
        workers.shutdownNow()
    }
}
