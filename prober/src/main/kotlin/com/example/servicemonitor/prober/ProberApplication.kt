package com.example.servicemonitor.prober

import com.example.servicemonitor.prober.client.HttpServiceMonitorApi
import com.example.servicemonitor.prober.config.ProberConfig
import com.example.servicemonitor.prober.http.ControlledTarget
import com.example.servicemonitor.prober.http.ProbeHttpServer
import com.example.servicemonitor.prober.observability.ProbeLogger
import com.example.servicemonitor.prober.observability.ProbeMetrics
import com.example.servicemonitor.prober.scenario.ApiAvailabilityProbe
import com.example.servicemonitor.prober.scenario.BusinessProbe
import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutorCompletionService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

internal class ProberApplication(private val config: ProberConfig, private val logger: ProbeLogger) {
    private val loopExecutor = Executors.newVirtualThreadPerTaskExecutor()
    private val loopResults = ExecutorCompletionService<Int>(loopExecutor)
    private val shutdownComplete = CountDownLatch(1)

    fun run(runOnce: Boolean): Int {
        val shutdownHook = Thread {
            loopExecutor.shutdownNow()
            shutdownComplete.await(10, TimeUnit.SECONDS)
        }
        Runtime.getRuntime().addShutdownHook(shutdownHook)

        return try {
            ProbeMetrics().use { metrics ->
                val target = ControlledTarget()
                HttpServiceMonitorApi(config).use { api ->
                    ProbeHttpServer(config.port, metrics, target).use { server ->
                        server.start()
                        logger.log("prober_started", "port" to server.port, "once" to runOnce)

                        val businessProbe = BusinessProbe(config, api, metrics, target, logger)
                        val availabilityProbe = ApiAvailabilityProbe(api, metrics, logger)

                        startLoop { checkApiUntilStopped(availabilityProbe) }
                        startLoop { runBusinessCycles(businessProbe, runOnce) }
                        val exitCode = loopResults.take().get()
                        loopExecutor.shutdownNow()
                        loopExecutor.awaitTermination(10, TimeUnit.SECONDS)
                        exitCode
                    }
                }
            }
        } finally {
            loopExecutor.shutdownNow()
            try {
                Runtime.getRuntime().removeShutdownHook(shutdownHook)
            } catch (_: IllegalStateException) {
                // A signal has already started JVM shutdown.
            }
            try {
                logger.log("prober_stopped")
            } finally {
                shutdownComplete.countDown()
            }
        }
    }

    private fun checkApiUntilStopped(probe: ApiAvailabilityProbe): Int {
        while (!Thread.currentThread().isInterrupted) {
            probe.check()
            Thread.sleep(config.apiCheckIntervalMs)
        }
        return 0
    }

    private fun runBusinessCycles(probe: BusinessProbe, runOnce: Boolean): Int {
        while (!Thread.currentThread().isInterrupted) {
            val succeeded = probe.runCycle()
            if (runOnce) return if (succeeded) 0 else 1
            Thread.sleep(config.cycleIntervalMs)
        }
        return 0
    }

    private fun startLoop(action: () -> Int) {
        loopResults.submit(Callable {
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
}
