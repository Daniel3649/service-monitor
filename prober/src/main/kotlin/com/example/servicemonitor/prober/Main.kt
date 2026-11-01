package com.example.servicemonitor.prober

import com.example.servicemonitor.prober.config.ProberConfig
import com.example.servicemonitor.prober.observability.ProbeLogger
import kotlin.system.exitProcess

fun main(args: Array<String>) {
    require(args.all { it == "--once" }) { "Usage: service-monitor-business-prober [--once]" }
    val application = ProberApplication(ProberConfig.fromEnv(), ProbeLogger.stdout())
    val exitCode = application.run(runOnce = "--once" in args)
    if (exitCode != 0) exitProcess(exitCode)
}
