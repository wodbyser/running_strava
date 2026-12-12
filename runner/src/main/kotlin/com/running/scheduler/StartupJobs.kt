package com.running.scheduler

import org.slf4j.Logger
import java.time.Duration

/**
 * Runs [block] once on its own daemon thread after [delay], started when the app is ready. The app answers requests
 * immediately and a failing sync never stops the start-up.
 */
fun runAfterStartup(name: String, delay: Duration, log: Logger, block: () -> Unit) {
    Thread({
        try {
            if (!delay.isZero) Thread.sleep(delay.toMillis())
            block()
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
        } catch (e: Exception) {
            log.warn("Start-up job '{}' failed: {}", name, e.javaClass.simpleName)
        }
    }, name).apply { isDaemon = true; start() }
}
